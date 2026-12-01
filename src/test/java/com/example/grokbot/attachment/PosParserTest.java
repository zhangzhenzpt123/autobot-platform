package com.example.grokbot.attachment;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class PosParserTest {

    private final PosParser parser = new PosParser();

    @Test
    void parsesSequenceAndRendersDrawio() {
        String json = """
                {"diagram":{"elements":{"elements":{
                  "title":{"name":"text","textBlock":[{"text":"用户登录注册时序图"}]},
                  "life1":{"name":"uml2_5_sequence_life_line","props":{"x":100},"textBlock":[{"text":"用户"}]},
                  "life2":{"name":"uml2_5_sequence_life_line","props":{"x":300},"textBlock":[{"text":"登录服务"}]},
                  "msg":{"name":"linker","text":"提交登录请求","from":{"x":110},"to":{"x":310},"points":[{"y":140}]}
                }}}}
                """;
        PosParser.PosDocument document = parser.parse("login.pos",
                json.getBytes(StandardCharsets.UTF_8));
        assertThat(document.type()).isEqualTo("sequence");
        assertThat(document.suggestedFormat()).isEqualTo("drawio");
        assertThat(document.title()).isEqualTo("用户登录注册时序图");
        assertThat(document.actors()).extracting(PosParser.Actor::label)
                .containsExactly("用户", "登录服务");
        assertThat(document.messages()).hasSize(1);
        assertThat(document.text()).contains("提交登录请求");

        String drawio = parser.render(document, null);
        assertThat(drawio).contains("<mxfile").contains("提交登录请求").contains("登录服务");
    }

    @Test
    void parsesMindMapAndRendersMarkdownOutline() {
        String json = """
                {"diagram":{"elements":{"title":"东京旅游攻略","structure":"mind_right","children":[
                  {"title":"行前准备","children":[{"title":"签证"},{"title":"交通卡"}]},
                  {"title":"每日行程","children":[{"title":"浅草寺"}]}
                ]}}}
                """;
        PosParser.PosDocument document = parser.parse("tokyo.pos",
                json.getBytes(StandardCharsets.UTF_8));
        assertThat(document.type()).isEqualTo("mindmap");
        assertThat(document.suggestedFormat()).isEqualTo("markdown");
        assertThat(document.title()).isEqualTo("东京旅游攻略");
        assertThat(document.outline()).hasSize(5);
        assertThat(document.text()).contains("# 东京旅游攻略").contains("浅草寺");
        assertThat(parser.render(document, null)).contains("## 行前准备");
    }
}
