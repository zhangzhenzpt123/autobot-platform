package com.example.grokbot.deliverable.mermaid;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MermaidSyntaxCheckerTest {

    @Test
    void acceptsValidFlowchartWithSubgraphAndQuotedLabels() {
        var result = MermaidSyntaxChecker.check("""
                flowchart TD
                  A["开始 (接收请求)"] --> B{"是否通过?"}
                  B -->|是| C[进入审批]
                  subgraph 审批流程
                    C --> D[完成]
                  end
                  classDef done fill:#e8f5e9
                """);
        assertThat(result.valid()).isTrue();
        assertThat(result.diagramType()).isEqualTo("flowchart");
        assertThat(result.issues()).isEmpty();
        assertThat(result.metrics()).containsEntry("nodes", 4);
    }

    @Test
    void acceptsGraphHeaderWithEdgesWithoutSpaces() {
        var result = MermaidSyntaxChecker.check("""
                graph LR
                  A-->B
                  B-.->C
                """);
        assertThat(result.valid()).isTrue();
        assertThat(result.metrics()).containsEntry("edges", 2);
    }

    @Test
    void acceptsValidSequenceDiagram() {
        var result = MermaidSyntaxChecker.check("""
                sequenceDiagram
                  autonumber
                  participant U as 用户
                  participant S as 服务端
                  U->>S: 登录请求
                  Note right of S: 校验签名
                  alt 校验通过
                    S-->>U: Token
                  else 校验失败
                    S-->>U: 401
                  end
                """);
        assertThat(result.valid()).isTrue();
        assertThat(result.diagramType()).isEqualTo("sequence");
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void rejectsSequenceMessageWithoutColon() {
        var result = MermaidSyntaxChecker.check("""
                sequenceDiagram
                  A->>B hello
                """);
        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("missing-message-text");
    }

    @Test
    void rejectsUnclosedSubgraphAndBlock() {
        var flowchart = MermaidSyntaxChecker.check("""
                flowchart TD
                  subgraph One
                    A --> B
                """);
        assertThat(flowchart.valid()).isFalse();
        assertThat(flowchart.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("unclosed-subgraph");

        var sequence = MermaidSyntaxChecker.check("""
                sequenceDiagram
                  loop Every minute
                    A->>B: ping
                """);
        assertThat(sequence.valid()).isFalse();
        assertThat(sequence.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("unclosed-block");
    }

    @Test
    void rejectsUnquotedParenthesesAndInvalidArrow() {
        var parens = MermaidSyntaxChecker.check("""
                flowchart TD
                  A[开始(审批)] --> B[结束]
                """);
        assertThat(parens.valid()).isFalse();
        assertThat(parens.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("unquoted-label-parenthesis");

        var arrow = MermaidSyntaxChecker.check("""
                flowchart TD
                  A -> B
                """);
        assertThat(arrow.valid()).isFalse();
        assertThat(arrow.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("invalid-arrow");
    }

    @Test
    void acceptsClassAndStateDiagrams() {
        var classes = MermaidSyntaxChecker.check("""
                classDiagram
                  class Animal {
                    +String name
                    +int age
                  }
                  class Dog
                  Animal <|-- Dog : inherits
                """);
        assertThat(classes.valid()).isTrue();
        assertThat(classes.metrics()).containsEntry("classes", 2);

        var states = MermaidSyntaxChecker.check("""
                stateDiagram-v2
                  [*] --> Idle
                  Idle --> Running : start
                  state Running {
                    [*] --> Working
                    Working --> Done
                  }
                  Running --> Idle : stop
                """);
        assertThat(states.valid()).isTrue();
    }

    @Test
    void acceptsErGanttAndPieDiagrams() {
        var er = MermaidSyntaxChecker.check("""
                erDiagram
                  CUSTOMER ||--o{ ORDER : places
                  ORDER ||--|{ LINE-ITEM : contains
                  CUSTOMER }|..|{ DELIVERY-ADDRESS : uses
                """);
        assertThat(er.valid()).isTrue();
        assertThat(er.metrics()).containsEntry("edges", 3);

        var gantt = MermaidSyntaxChecker.check("""
                gantt
                  title 发布计划
                  dateFormat YYYY-MM-DD
                  section 设计
                  需求评审 :done, des1, 2026-11-01, 3d
                  方案定稿 :active, des2, 2026-11-05, 5d
                """);
        assertThat(gantt.valid()).isTrue();
        assertThat(gantt.metrics()).containsEntry("tasks", 2);

        var pie = MermaidSyntaxChecker.check("""
                pie showData
                  title 渠道占比
                  "官网" : 42
                  "伙伴" : 18
                """);
        assertThat(pie.valid()).isTrue();
        assertThat(pie.metrics()).containsEntry("slices", 2);
    }

    @Test
    void rejectsEmptyUnknownAndStructurallyBrokenSources() {
        assertThat(MermaidSyntaxChecker.check("   ").valid()).isFalse();
        assertThat(MermaidSyntaxChecker.check("%% only a comment").valid()).isFalse();

        var unknown = MermaidSyntaxChecker.check("hello world");
        assertThat(unknown.valid()).isFalse();
        assertThat(unknown.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("unknown-diagram-type");

        var gantt = MermaidSyntaxChecker.check("""
                gantt
                  title Empty
                """);
        assertThat(gantt.valid()).isFalse();
        assertThat(gantt.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("gantt-missing-tasks");

        var pie = MermaidSyntaxChecker.check("""
                pie
                  title Empty
                """);
        assertThat(pie.valid()).isFalse();

        var brokenEr = MermaidSyntaxChecker.check("""
                erDiagram
                  CUSTOMER places ORDER
                """);
        assertThat(brokenEr.valid()).isFalse();
        assertThat(brokenEr.issues()).extracting(MermaidSyntaxChecker.Issue::code)
                .contains("invalid-relationship");
    }

    @Test
    void acceptsTemplateGeneratorOutput() {
        String generated = """
                flowchart TD
                  root["产品发布说明"]
                  root --> s0["亮点"]
                  s0 --> s0_0["多 Agent 协作"]
                  root --> s1["风险提示"]
                """;
        assertThat(MermaidSyntaxChecker.check(generated).valid()).isTrue();
    }
}
