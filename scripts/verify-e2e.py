#!/usr/bin/env python3
"""Live end-to-end smoke/verification for a running AutoBot instance.

Usage:
  python3 scripts/verify-e2e.py [base-url]

Requires only the Python standard library and curl (for multipart upload/headers).
The service is expected to run in deterministic/offline mode for stable CI-like runs.
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8080"
USER = "demo-user"
HEADERS = {"X-User-Id": USER, "Accept": "application/json"}
RESULTS = []


def check(name, ok, detail=""):
    RESULTS.append((name, bool(ok), detail))
    print(("PASS " if ok else "FAIL ") + name + ((" :: " + str(detail)[:300]) if detail else ""))


def call(method, path, body=None, headers=None, timeout=40):
    data = None
    request_headers = dict(HEADERS)
    if headers:
        request_headers.update(headers)
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        request_headers["Content-Type"] = "application/json"
    request = urllib.request.Request(BASE + path, data=data, method=method,
                                     headers=request_headers)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read()
            content_type = response.headers.get("content-type", "")
            parsed = None
            if raw:
                if "json" in content_type:
                    parsed = json.loads(raw.decode("utf-8"))
                else:
                    parsed = raw.decode("utf-8", "replace")
            return response.status, dict(response.headers), parsed
    except urllib.error.HTTPError as error:
        raw = error.read()
        parsed = None
        if raw:
            try:
                parsed = json.loads(raw.decode("utf-8"))
            except Exception:
                parsed = raw.decode("utf-8", "replace")
        return error.code, dict(error.headers), parsed


def wait_task(task_id, timeout=60):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        status, _, task = call("GET", "/v1/tasks/" + task_id)
        last = task
        if status == 200 and isinstance(task, dict) and task.get("status") in (
                "SUCCEEDED", "FAILED", "CANCELLED", "EXPIRED"):
            return task
        time.sleep(0.5)
    raise RuntimeError("task did not finish: %s last=%s" % (task_id, last))


def wait_brain(run_id, timeout=90):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        status, _, run = call("GET", "/v1/brain/runs/" + run_id)
        last = run
        if status == 200 and isinstance(run, dict) and run.get("status") in ("SUCCEEDED", "FAILED"):
            return run
        time.sleep(0.7)
    raise RuntimeError("brain run did not finish: %s last=%s" % (run_id, last))


def curl(args, timeout=60):
    return subprocess.run(args, capture_output=True, text=True, timeout=timeout)


def main():
    status, _, health = call("GET", "/actuator/health")
    check("health UP", status == 200 and health.get("status") == "UP", health)
    status, headers, info = call("GET", "/v1/system/info")
    check("system info", status == 200 and info.get("application") == "autobot-platform", info)
    check("security headers", headers.get("X-Content-Type-Options") == "nosniff"
          and headers.get("X-Frame-Options") == "DENY" and "Content-Security-Policy" in headers,
          list(headers))
    check("auth posture exposed", info.get("authEnabled") is False
          and info.get("trustsUserIdHeader") is True, info)
    check("skills/tools registered", (info.get("skills") or 0) >= 10
          and (info.get("tools") or 0) >= 10, info)

    status, _, page = call("GET", "/", headers={"Accept": "text/html"})
    check("console page", status == 200 and "AutoBot" in page, "bytes=%d" % len(page or ""))
    check("console memory tab", "tabbtn-memories" in page and "loadMemories" in page, "")

    status, _, bots = call("GET", "/v1/builtin-bots")
    bot_items = (bots or {}).get("items", []) if isinstance(bots, dict) else []
    check("builtin bots", status == 200 and len(bot_items) >= 8, "count=%d" % len(bot_items))
    check("PPTX bot registered", any(bot.get("format") == "pptx" for bot in bot_items),
          [bot.get("format") for bot in bot_items])
    markdown = next((bot for bot in bot_items if bot.get("format") == "markdown"), None)
    if not markdown:
        raise SystemExit("no markdown builtin bot")
    bot_id = markdown["botId"]

    status, _, conversation = call("POST", "/v1/bots/" + bot_id + "/chats",
                                   {"title": "e2e verification", "type": "DIRECT"})
    check("create conversation", status == 200 and conversation.get("conversationId"), conversation)
    conv_id = conversation["conversationId"]

    status, _, turn1 = call("POST", "/v1/chats/" + conv_id + "/messages",
                            {"content": "生成一份简短的 v1 发布说明 Markdown 文档", "metadata": {}})
    check("send first message", status == 200 and turn1.get("taskIds"), turn1)
    task1 = wait_task(turn1["taskIds"][0])
    check("first task succeeded", task1.get("status") == "SUCCEEDED", task1.get("status"))

    # Deliverables are generated asynchronously by the task-completed listener, so poll briefly
    # instead of racing the event handler right after the task reaches SUCCEEDED.
    artifact_items = []
    status = 0
    deadline = time.time() + 15
    while time.time() < deadline:
        status, _, artifacts = call("GET", "/v1/artifacts?taskId=" + task1["taskId"])
        artifact_items = (artifacts or {}).get("items", []) if isinstance(artifacts, dict) else []
        if status == 200 and artifact_items:
            break
        time.sleep(0.3)
    check("first artifact produced", status == 200 and len(artifact_items) >= 1,
          "count=%d" % len(artifact_items))
    base_artifact = artifact_items[0] if artifact_items else None

    status, _, runs = call("GET", "/v1/tasks/" + task1["taskId"] + "/runs")
    run_items = (runs or {}).get("items", []) if isinstance(runs, dict) else []
    usage = run_items[0].get("usage", {}) if run_items else {}
    check("run usage has context metrics", "contextTokens" in usage, usage)

    status, _, preview = call("GET", "/v1/tasks/" + task1["taskId"] + "/context")
    check("context preview", status == 200 and bool((preview or {}).get("contextBlock")), "")

    if base_artifact:
        download = curl(["curl", "-sS", "-D", "-", "-o", "/tmp/e2e-artifact.bin",
                         BASE + "/v1/artifacts/" + base_artifact["artifactId"] + "/content"])
        check("artifact download headers", "content-disposition: attachment" in download.stdout.lower()
              and "x-content-type-options: nosniff" in download.stdout.lower(), download.stdout[:200])
        check("artifact content non-empty", os.path.getsize("/tmp/e2e-artifact.bin") > 0, "")

    status, _, turn2 = call("POST", "/v1/chats/" + conv_id + "/messages",
                            {"content": "把标题改短，并增加 FAQ 章节", "metadata": {}})
    check("send follow-up", status == 200 and turn2.get("taskIds"), turn2)
    task2 = wait_task(turn2["taskIds"][0])
    check("follow-up task succeeded", task2.get("status") == "SUCCEEDED", task2.get("status"))
    check("follow-up has previous artifact ref", bool(task2.get("context", {}).get("previousArtifactId")),
          task2.get("context", {}).get("previousArtifactId"))
    status, _, runs2 = call("GET", "/v1/tasks/" + task2["taskId"] + "/runs")
    runs2_items = (runs2 or {}).get("items", []) if isinstance(runs2, dict) else []
    usage2 = runs2_items[0].get("usage", {}) if runs2_items else {}
    check("follow-up loaded artifact + history", int(usage2.get("artifactCount", 0)) >= 1
          and int(usage2.get("recentMessageCount", 0)) >= 1, usage2)
    status, _, preview2 = call("GET", "/v1/tasks/" + task2["taskId"] + "/context")
    check("follow-up preview references artifact", base_artifact is not None
          and base_artifact["artifactId"] in (preview2 or {}).get("contextBlock", ""), "")

    sse = curl(["curl", "-sS", "-N", "--max-time", "3",
                BASE + "/v1/tasks/" + task1["taskId"] + "/events"])
    check("SSE event stream", "TASK_COMPLETED" in sse.stdout or "RUN_COMPLETED" in sse.stdout,
          sse.stdout[:120])

    memory_content = "e2e-memory-" + str(int(time.time()))
    status, _, _ = call("POST", "/v1/memories", {"botId": bot_id, "type": "FACT",
                                                 "layer": "SEMANTIC", "content": memory_content,
                                                 "importance": 0.8})
    check("memory write", status in (200, 201, 204), status)
    status, _, memories = call("GET", "/v1/memories/all?botId=" + bot_id + "&limit=100")
    memory_items = (memories or {}).get("items", []) if isinstance(memories, dict) else []
    memory = next((item for item in memory_items if item.get("content") == memory_content), None)
    check("memory list contains new memory", memory is not None, "count=%d" % len(memory_items))
    if memory:
        memory_id = memory["memoryId"]
        status, _, pinned = call("POST", "/v1/memories/" + memory_id + "/pin?pinned=true")
        check("memory pin", status == 200 and pinned.get("metadata", {}).get("pinned") is True, pinned)
        status, _, single = call("GET", "/v1/memories/" + memory_id)
        check("memory get", status == 200 and single.get("memoryId") == memory_id, single)
        status, _, _ = call("DELETE", "/v1/memories/" + memory_id)
        check("memory delete", status in (200, 204), status)
        status, _, _ = call("GET", "/v1/memories/" + memory_id)
        check("memory deleted 404", status == 404, status)

    attachment_path = "/tmp/e2e-attachment.md"
    with open(attachment_path, "w", encoding="utf-8") as handle:
        handle.write("E2E_ATTACHMENT_MARKER: attachment continuity check.\n")
    upload = curl(["curl", "-sS", "-X", "POST", "-H", "X-User-Id: " + USER,
                   "-F", "file=@" + attachment_path + ";type=text/markdown",
                   BASE + "/v1/attachments"])
    try:
        attachment = json.loads(upload.stdout)
    except Exception:
        attachment = None
    check("attachment upload", isinstance(attachment, dict) and attachment.get("attachmentId"),
          upload.stdout[:200])
    if isinstance(attachment, dict) and attachment.get("attachmentId"):
        attachment_id = attachment["attachmentId"]
        status, _, turn3 = call("POST", "/v1/chats/" + conv_id + "/messages",
                                {"content": "请根据附件生成摘要", "metadata": {},
                                 "attachmentIds": [attachment_id]})
        task3 = wait_task(turn3["taskIds"][0])
        check("attachment turn succeeded", task3.get("status") == "SUCCEEDED", task3.get("status"))
        check("attachment ids in task context",
              attachment_id in task3.get("context", {}).get("attachmentIds", []),
              task3.get("context", {}).get("attachmentIds"))
        check("attachment kept out of goal", "E2E_ATTACHMENT_MARKER" not in task3.get("goal", ""),
              task3.get("goal", "")[:120])
        status, _, preview3 = call("GET", "/v1/tasks/" + task3["taskId"] + "/context")
        check("attachment content injected via context",
              "E2E_ATTACHMENT_MARKER" in (preview3 or {}).get("contextBlock", ""), "")
        status, _, turn4 = call("POST", "/v1/chats/" + conv_id + "/messages",
                                {"content": "继续，不要丢失之前的附件", "metadata": {}})
        task4 = wait_task(turn4["taskIds"][0])
        check("earlier attachment carried to follow-up",
              attachment_id in (task4.get("context", {}).get("conversationAttachmentIds") or []),
              task4.get("context", {}).get("conversationAttachmentIds"))
        download = curl(["curl", "-sS", "-D", "-", "-o", "/tmp/e2e-attachment.bin",
                         BASE + "/v1/attachments/" + attachment_id + "/content"])
        check("attachment content headers",
              "content-disposition: attachment" in download.stdout.lower()
              and "x-content-type-options: nosniff" in download.stdout.lower(),
              download.stdout[:200])

    # PPTX generation: binary artifact, real zip/OOXML container and slide metadata.
    deck_source = """# 验证演示文稿
> 面向管理层 / 简洁
---
## 背景
- 验证 PPT 生成
- 验证二进制下载
---
## 结论 / 下一步
- 批准验证
"""
    status, _, pptx_result = call("POST", "/v1/deliverables", {
        "format": "pptx", "title": "验证演示文稿", "content": deck_source,
        "metadata": {"pptTemplate": "tech", "pptTheme": "ocean",
                     "pptIcons": True, "pptIllustrations": True}})
    check("pptx deliverable generated", status == 200 and pptx_result.get("format") == "pptx"
          and pptx_result.get("mimeType", "").find("presentationml") != -1, pptx_result)
    if isinstance(pptx_result, dict) and pptx_result.get("artifactId"):
        status, _, pptx_artifact = call("GET", "/v1/artifacts/" + pptx_result["artifactId"])
        pptx_meta = pptx_artifact.get("metadata", {}) if isinstance(pptx_artifact, dict) else {}
        check("pptx slide metadata", status == 200
              and int(pptx_meta.get("slideCount", 0)) >= 3, pptx_meta)
        check("pptx design metadata", pptx_meta.get("pptTemplate") == "tech"
              and pptx_meta.get("pptTheme") == "ocean"
              and int(pptx_meta.get("pptIconCount", 0)) > 0
              and int(pptx_meta.get("pptImageCount", 0)) >= 1, pptx_meta)
        download = curl(["curl", "-sS", "-D", "-", "-o", "/tmp/e2e-deck.pptx",
                         BASE + "/v1/artifacts/" + pptx_result["artifactId"] + "/content"])
        with open("/tmp/e2e-deck.pptx", "rb") as handle:
            magic = handle.read(2)
        check("pptx binary content", magic == b"PK", magic)


    # Mind map bot and Markdown <-> mind map / PowerPoint conversions.
    check("mindmap bot registered", any(bot.get("format") == "mindmap" for bot in bot_items),
          [bot.get("format") for bot in bot_items])
    status, _, map_result = call("POST", "/v1/deliverables", {
        "format": "mindmap", "title": "验证思维导图",
        "content": "# 验证思维导图\n## 结构\n- 中心主题\n- 一级分支\n## 转换\n- Markdown\n- PowerPoint\n"})
    check("mindmap deliverable generated", status == 200
          and map_result.get("format") == "mindmap"
          and str(map_result.get("fileName", "")).endswith(".mindmap.json"), map_result)
    if isinstance(map_result, dict) and map_result.get("artifactId"):
        status, _, map_meta = call("GET", "/v1/artifacts/" + map_result["artifactId"])
        check("mindmap artifact metadata", status == 200
              and map_meta.get("metadata", {}).get("deliverableFormat") == "mindmap", map_meta)
        download = curl(["curl", "-sS", "-o", "/tmp/e2e-mindmap.json",
                         BASE + "/v1/artifacts/" + map_result["artifactId"] + "/content"])
        try:
            with open("/tmp/e2e-mindmap.json", encoding="utf-8") as handle:
                map_json = json.load(handle)
        except Exception:
            map_json = None
        check("mindmap content", isinstance(map_json, dict)
              and map_json.get("type") == "mindmap"
              and map_json.get("root", {}).get("title") == "验证思维导图", map_json)

    if base_artifact:
        status, _, targets = call("GET", "/v1/artifacts/" + base_artifact["artifactId"]
                                  + "/conversions")
        target_formats = [item.get("format") for item in (targets or {}).get("targets", [])]
        check("markdown conversion targets", status == 200
              and "mindmap" in target_formats and "pptx" in target_formats, target_formats)

        status, _, md_to_map = call("POST", "/v1/artifacts/" + base_artifact["artifactId"]
                                    + "/conversions",
                                    {"targetFormat": "mindmap", "title": "验证脑图"})
        check("markdown to mindmap conversion", status == 200
              and md_to_map.get("format") == "mindmap", md_to_map)
        if isinstance(md_to_map, dict) and md_to_map.get("artifactId"):
            download = curl(["curl", "-sS", "-o", "/tmp/e2e-converted.json",
                             BASE + "/v1/artifacts/" + md_to_map["artifactId"] + "/content"])
            try:
                with open("/tmp/e2e-converted.json", encoding="utf-8") as handle:
                    converted = json.load(handle)
            except Exception:
                converted = None
            check("converted mindmap content", isinstance(converted, dict)
                  and converted.get("type") == "mindmap", converted)
            status, _, map_to_md = call("POST", "/v1/artifacts/" + md_to_map["artifactId"]
                                        + "/conversions", {"targetFormat": "markdown"})
            check("mindmap to markdown conversion", status == 200
                  and map_to_md.get("format") == "markdown", map_to_md)
            if isinstance(map_to_md, dict) and map_to_md.get("artifactId"):
                download = curl(["curl", "-sS", "-o", "/tmp/e2e-restored.md",
                                 BASE + "/v1/artifacts/" + map_to_md["artifactId"] + "/content"])
                with open("/tmp/e2e-restored.md", encoding="utf-8") as handle:
                    restored = handle.read()
                check("restored markdown outline", "# " in restored and len(restored) > 20,
                      restored[:200])

        status, _, md_to_ppt = call("POST", "/v1/artifacts/" + base_artifact["artifactId"]
                                    + "/conversions",
                                    {"targetFormat": "pptx", "title": "验证转换 PPT"})
        check("markdown to pptx conversion", status == 200
              and md_to_ppt.get("format") == "pptx"
              and md_to_ppt.get("sizeBytes", 0) > 1000, md_to_ppt)
        if isinstance(md_to_ppt, dict) and md_to_ppt.get("artifactId"):
            download = curl(["curl", "-sS", "-o", "/tmp/e2e-converted-deck.pptx",
                             BASE + "/v1/artifacts/" + md_to_ppt["artifactId"] + "/content"])
            with open("/tmp/e2e-converted-deck.pptx", "rb") as handle:
                converted_deck = handle.read()
            check("converted pptx binary", converted_deck[:2] == b"PK" and len(converted_deck) > 1000,
                  len(converted_deck))
            status, _, ppt_to_md = call("POST", "/v1/artifacts/" + md_to_ppt["artifactId"]
                                        + "/conversions", {"targetFormat": "markdown"})
            check("pptx to markdown conversion", status == 200
                  and ppt_to_md.get("format") == "markdown", ppt_to_md)
            if isinstance(ppt_to_md, dict) and ppt_to_md.get("artifactId"):
                download = curl(["curl", "-sS", "-o", "/tmp/e2e-restored-deck.md",
                                 BASE + "/v1/artifacts/" + ppt_to_md["artifactId"] + "/content"])
                with open("/tmp/e2e-restored-deck.md", encoding="utf-8") as handle:
                    restored_deck = handle.read()
                check("restored pptx markdown outline",
                      "# " in restored_deck and "## " in restored_deck, restored_deck[:200])

    # System architecture bot: canonical JSON, SVG and editable draw.io export.
    check("architecture bot registered",
          any(bot.get("format") == "architecture" for bot in bot_items),
          [bot.get("format") for bot in bot_items])
    architecture_doc = {
        "type": "architecture", "version": "1.0", "title": "验收系统架构",
        "description": "端到端验收",
        "style": {"theme": "blueprint", "layout": "layered", "direction": "LR",
                  "showLegend": True},
        "groups": [{"id": "client", "title": "客户端"},
                   {"id": "service", "title": "服务层"},
                   {"id": "data", "title": "数据层"}],
        "nodes": [
            {"id": "web", "title": "Web 控制台", "group": "client", "kind": "client",
             "tech": "React"},
            {"id": "api", "title": "API 网关", "group": "client", "kind": "gateway",
             "tech": "Kong"},
            {"id": "svc", "title": "会话服务", "group": "service", "kind": "service",
             "tech": "Spring Boot"},
            {"id": "db", "title": "PostgreSQL", "group": "data", "kind": "database",
             "tech": "主从"}
        ],
        "edges": [
            {"id": "e1", "from": "web", "to": "api", "label": "HTTPS", "kind": "sync"},
            {"id": "e2", "from": "api", "to": "svc", "label": "REST", "kind": "sync"},
            {"id": "e3", "from": "svc", "to": "db", "label": "SQL", "kind": "data"}
        ]
    }
    status, _, arch_result = call("POST", "/v1/deliverables", {
        "format": "architecture", "title": "验收系统架构",
        "content": json.dumps(architecture_doc, ensure_ascii=False)})
    check("architecture deliverable generated", status == 200
          and arch_result.get("format") == "architecture"
          and str(arch_result.get("fileName", "")).endswith(".architecture.json"),
          arch_result)
    if isinstance(arch_result, dict) and arch_result.get("artifactId"):
        status, _, arch_targets = call("GET", "/v1/artifacts/" + arch_result["artifactId"]
                                       + "/conversions")
        arch_formats = [item.get("format") for item in
                        (arch_targets or {}).get("targets", [])]
        check("architecture conversion targets", status == 200
              and "drawio" in arch_formats and "svg" in arch_formats, arch_formats)
        status, _, arch_drawio = call("POST", "/v1/artifacts/" + arch_result["artifactId"]
                                      + "/conversions", {"targetFormat": "drawio"})
        check("architecture to drawio", status == 200
              and arch_drawio.get("format") == "drawio", arch_drawio)
        if isinstance(arch_drawio, dict) and arch_drawio.get("artifactId"):
            download = curl(["curl", "-sS", "-o", "/tmp/e2e-architecture.drawio",
                             BASE + "/v1/artifacts/" + arch_drawio["artifactId"] + "/content"])
            with open("/tmp/e2e-architecture.drawio", encoding="utf-8") as handle:
                drawio_xml = handle.read()
            check("architecture drawio content", "<mxfile" in drawio_xml
                  and "会话服务" in drawio_xml, drawio_xml[:200])
        status, _, arch_svg = call("POST", "/v1/artifacts/" + arch_result["artifactId"]
                                   + "/conversions", {"targetFormat": "svg"})
        check("architecture to svg", status == 200
              and arch_svg.get("format") == "svg", arch_svg)
        if isinstance(arch_svg, dict) and arch_svg.get("artifactId"):
            download = curl(["curl", "-sS", "-o", "/tmp/e2e-architecture.svg",
                             BASE + "/v1/artifacts/" + arch_svg["artifactId"] + "/content"])
            with open("/tmp/e2e-architecture.svg", encoding="utf-8") as handle:
                arch_svg_text = handle.read()
            check("architecture svg content", arch_svg_text.startswith("<svg")
                  and "验收系统架构" in arch_svg_text, arch_svg_text[:200])

    status, _, tools = call("GET", "/v1/tools?limit=100")
    tool_items = (tools or {}).get("items", []) if isinstance(tools, dict) else []
    check("tool catalog", status == 200 and len(tool_items) >= 10, "count=%d" % len(tool_items))
    status, _, denied = call("POST", "/v1/tools/http.fetch/invoke",
                             {"botId": bot_id, "arguments": {"url": "https://example.com/"}})
    check("http.fetch denies non-allowlisted host", status == 200
          and denied.get("success") is False, denied)
    status, _, write_result = call("POST", "/v1/tools/fs.write/invoke",
                                   {"botId": bot_id, "arguments": {"path": "e2e-tool.txt",
                                                                   "content": "hello-sandbox"}})
    check("fs.write tool", status == 200 and write_result.get("success") is True, write_result)
    status, _, read_result = call("POST", "/v1/tools/fs.read/invoke",
                                  {"botId": bot_id, "arguments": {"path": "e2e-tool.txt"}})
    check("fs.read tool roundtrip", status == 200 and read_result.get("success") is True
          and (read_result.get("output") or {}).get("content") == "hello-sandbox", read_result)

    status, _, sandbox = call("POST", "/v1/sandboxes",
                              {"botId": bot_id, "metadata": {"purpose": "e2e"}})
    check("sandbox create", status == 200 and sandbox.get("sandboxId"), sandbox)
    if isinstance(sandbox, dict) and sandbox.get("sandboxId"):
        status, _, command = call("POST", "/v1/sandboxes/" + sandbox["sandboxId"] + "/commands",
                                  {"command": "pwd && echo hello-sandbox", "workingDirectory": "",
                                   "timeoutSeconds": "10", "environment": {}})
        check("sandbox command", status == 200 and command.get("exitCode") == 0
              and "hello-sandbox" in command.get("stdout", ""), command)

    status, _, approval_result = call("POST", "/v1/tools/shell.exec/invoke",
                                      {"botId": bot_id,
                                       "arguments": {"command": "echo approval-check"}})
    approval_id = ((approval_result or {}).get("metadata") or {}).get("approvalId")
    check("high-risk tool requests approval", status == 200
          and (approval_result.get("metadata") or {}).get("requiresApproval") is True, approval_result)
    if approval_id:
        status, _, approvals = call("GET", "/v1/approvals")
        approval_items = (approvals or {}).get("items", []) if isinstance(approvals, dict) else []
        check("approval pending listed",
              any(item.get("approvalId") == approval_id for item in approval_items),
              "count=%d" % len(approval_items))
        status, _, decided = call("POST", "/v1/approvals/" + approval_id + "/decision",
                                  {"decision": "DENY", "decidedBy": "e2e"})
        check("approval decision", status == 200
              and decided.get("status") in ("DENIED", "APPROVED"), decided)

    status, _, skills = call("GET", "/v1/skills?limit=100")
    skill_items = (skills or {}).get("items", []) if isinstance(skills, dict) else []
    check("skill catalog", status == 200 and len(skill_items) >= 10, "count=%d" % len(skill_items))

    status, _, routine = call("POST", "/v1/routines", {
        "name": "e2e routine", "botId": bot_id, "triggerType": "CRON",
        "triggerExpression": "0 9 * * *", "timezone": "Asia/Shanghai",
        "input": {"prompt": "生成一条验证消息"}, "enabled": True})
    check("routine create", status == 200 and routine.get("routineId"), routine)
    if isinstance(routine, dict) and routine.get("routineId"):
        routine_id = routine["routineId"]
        status, _, run = call("POST", "/v1/routines/" + routine_id + "/trigger")
        check("routine trigger", status == 200 and run.get("taskId"), run)
        if isinstance(run, dict) and run.get("taskId"):
            routine_task = wait_task(run["taskId"])
            check("routine task succeeded", routine_task.get("status") == "SUCCEEDED",
                  routine_task.get("status"))
        status, _, _ = call("DELETE", "/v1/routines/" + routine_id)
        check("routine delete", status in (200, 204), status)

    status, _, brain = call("POST", "/v1/brain/runs", {
        "prompt": "生成一份简短的端到端验证报告", "title": "验证报告",
        "mode": "serial", "aggregationFormat": "markdown", "formats": ["markdown"]})
    check("brain run start", status == 200 and brain.get("brainRunId"), brain)
    if isinstance(brain, dict) and brain.get("brainRunId"):
        brain_run = wait_brain(brain["brainRunId"])
        check("brain run finished", brain_run.get("status") == "SUCCEEDED", brain_run.get("status"))
        check("brain run artifact", bool(brain_run.get("finalArtifactId")),
              brain_run.get("finalArtifactId"))

    status, _, settings = call("GET", "/v1/settings/llm")
    masked = str((settings or {}).get("apiKeyMasked", ""))
    check("llm settings masked", status == 200
          and (masked == "" or "•" in masked), settings)

    status, _, _ = call("GET", "/v1/tasks/" + task1["taskId"],
                        headers={"X-User-Id": "other-user"})
    check("tenant isolation for task", status == 404, status)
    status, _, other_artifacts = call("GET", "/v1/artifacts?taskId=" + task1["taskId"],
                                      headers={"X-User-Id": "other-user"})
    other_items = (other_artifacts or {}).get("items", []) if isinstance(other_artifacts, dict) else []
    check("tenant isolation for artifacts", status == 200 and len(other_items) == 0,
          "count=%d" % len(other_items))

    status, _, missing = call("GET", "/v1/tasks/does-not-exist")
    check("404 problem detail", status == 404 and isinstance(missing, dict)
          and missing.get("code") == "NOT_FOUND"
          and "stack" not in json.dumps(missing).lower(), missing)

    failed = [name for name, ok, _ in RESULTS if not ok]
    print("\n=== SUMMARY ===")
    print("total=%d passed=%d failed=%d" % (len(RESULTS), len(RESULTS) - len(failed), len(failed)))
    if failed:
        print("FAILED: " + ", ".join(failed))
        return 1
    print("ALL CHECKS PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
