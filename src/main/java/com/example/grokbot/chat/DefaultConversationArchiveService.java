package com.example.grokbot.chat;

import com.example.grokbot.artifact.ArtifactService;
import com.example.grokbot.artifact.domain.Artifact;
import com.example.grokbot.chat.domain.Conversation;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.common.util.Ids;
import com.example.grokbot.common.util.Texts;
import com.example.grokbot.task.TaskService;
import com.example.grokbot.task.domain.TaskQuery;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Default conversation archive service: collect task artifacts and zip them locally. */
@Service
public class DefaultConversationArchiveService implements ConversationArchiveService {

    private final ChatService chatService;
    private final TaskService tasks;
    private final ArtifactService artifacts;

    public DefaultConversationArchiveService(ChatService chatService, TaskService tasks,
            ArtifactService artifacts) {
        this.chatService = chatService;
        this.tasks = tasks;
        this.artifacts = artifacts;
    }

    @Override
    public Mono<List<Artifact>> artifacts(String userId, String conversationId) {
        return chatService.getConversation(userId, conversationId)
                .flatMap(conversation -> collect(userId, conversation));
    }

    private Mono<List<Artifact>> collect(String userId, Conversation conversation) {
        Set<String> botIds = new LinkedHashSet<>();
        if (!Texts.isBlank(conversation.botId())) {
            botIds.add(conversation.botId());
        }
        if (conversation.participantBotIds() != null) {
            botIds.addAll(conversation.participantBotIds());
        }
        List<String> bots = new ArrayList<>(botIds);
        if (bots.isEmpty()) {
            bots.add(null);
        }
        return reactor.core.publisher.Flux.fromIterable(bots)
                .concatMap(botId -> tasks.list(new TaskQuery(userId, botId, null, null, 200, 0)))
                .flatMapIterable(list -> list)
                .filter(task -> conversation.conversationId().equals(task.conversationId()))
                .concatMap(task -> artifacts.findByTask(userId, task.taskId()))
                .collectList()
                .map(list -> dedupe(list));
    }

    private List<Artifact> dedupe(List<Artifact> list) {
        Map<String, Artifact> byId = new LinkedHashMap<>();
        for (Artifact artifact : list) {
            byId.putIfAbsent(artifact.artifactId(), artifact);
        }
        return List.copyOf(byId.values());
    }

    @Override
    public Mono<Archive> archive(String userId, String conversationId) {
        return chatService.getConversation(userId, conversationId)
                .flatMap(conversation -> collect(userId, conversation)
                        .flatMap(list -> Mono.fromCallable(() -> zip(conversation, list))
                                .subscribeOn(Schedulers.boundedElastic())));
    }

    private Archive zip(Conversation conversation, List<Artifact> list) throws Exception {
        String base = Texts.slug(Texts.isBlank(conversation.title())
                ? conversation.conversationId() : conversation.title());
        String fileName = base + "-artifacts.zip";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("conversationId", conversation.conversationId());
            manifest.put("title", conversation.title());
            manifest.put("artifactCount", list.size());
            manifest.put("generatedAt", Instant.now().toString());
            List<Map<String, Object>> entries = new ArrayList<>();
            Set<String> names = new LinkedHashSet<>();
            int index = 0;
            for (Artifact artifact : list) {
                String name = safeName(artifact.name(), artifact.artifactId(), index++);
                while (!names.add(name)) {
                    name = safeName(artifact.name(), artifact.artifactId(), index++);
                }
                byte[] content = artifacts.download(conversation.userId(), artifact.artifactId())
                        .block();
                zip.putNextEntry(new ZipEntry(name));
                if (content != null) {
                    zip.write(content);
                }
                zip.closeEntry();
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("file", name);
                entry.put("artifactId", artifact.artifactId());
                entry.put("taskId", artifact.taskId());
                entry.put("format", artifact.metadata().get("deliverableFormat"));
                entry.put("mimeType", artifact.mimeType());
                entry.put("sizeBytes", artifact.sizeBytes());
                entries.add(entry);
            }
            manifest.put("artifacts", entries);
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(com.example.grokbot.common.util.JsonUtils.write(manifest)
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return new Archive(fileName, bytes.toByteArray(), list.size());
    }

    private String safeName(String name, String artifactId, int index) {
        String value = Texts.isBlank(name) ? "artifact-" + index : name.strip();
        value = value.replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        value = value.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_");
        if (value.isBlank()) {
            value = "artifact-" + index;
        }
        return index == 0 ? value : value.replaceFirst("(\\.[^.]+)$", "-" + index + "$1");
    }
}
