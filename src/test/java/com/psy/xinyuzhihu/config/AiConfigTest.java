package com.psy.xinyuzhihu.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Spring AI 装配的"护栏"测试。
 *
 * <p>这些断言看起来是在检查源码文本，而不是行为 —— 这是有意为之。
 * 它们要锁死的不是"某段逻辑算得对不对"，而是几处**改动后不会立刻报错、
 * 却会让线上悄悄变哑**的约定：
 * <ul>
 *   <li>autoconfigure 被重新引进来 → 启动时按 {@code spring.ai.openai.*} 建模型，
 *       我们的 key 在 {@code app.ai.deepseek.*}，要么起不来，要么建出一个
 *       指向 api.openai.com 的模型（把 DeepSeek 的 key 发给别的域名）。</li>
 *   <li>树洞的模型调用少了"本轮用户消息" → Spring AI 抛
 *       {@code userText cannot be null...}，被 catch 吞掉，学生收到的永远是兜底文案，
 *       接口却一直是 200。这个失败在 2026-11 迁移时真的发生过一次。</li>
 *   <li>危机词闸被挪到模型调用之后 → 危机话要等模型回复完才被识别，
 *       而模型可能已经回了一句不合适的话。</li>
 * </ul>
 */
class AiConfigTest {

    private static final Path MAIN = Path.of("src", "main", "java", "com", "psy", "xinyuzhihu");
    private static final Path POM = Path.of("pom.xml");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /** pom 里必须排掉 spring-ai 的自动装配，理由见类注释 */
    @Test
    @DisplayName("pom 排除了 spring-ai-spring-boot-autoconfigure")
    void autoconfigureIsExcluded() throws IOException {
        String pom = read(POM);
        assertTrue(pom.contains("spring-ai-openai-spring-boot-starter"),
                "应通过 spring-ai-openai 这个 starter 引入 Spring AI");
        assertTrue(pom.contains("<artifactId>spring-ai-spring-boot-autoconfigure</artifactId>"),
                "必须排除 spring-ai 的 autoconfigure：它在启动时会按 spring.ai.openai.* "
                        + "去建模型，而本项目的 key 在 app.ai.deepseek.* 下");
    }

    /** 两套 ChatClient 都要有：陪伴（0.7）与结构化（0.4） */
    @Test
    @DisplayName("装配了 chatClient 与 strictChatClient 两个 Bean")
    void twoChatClients() throws IOException {
        String cfg = read(MAIN.resolve("config").resolve("AiConfig.java"));
        assertTrue(cfg.contains("public ChatClient chatClient("), "缺少陪伴用的 chatClient");
        assertTrue(cfg.contains("public ChatClient strictChatClient("), "缺少结构化用的 strictChatClient");
        // 结构化那套的温度必须是 0.4：报告/会诊要复述具体数字，温度高了会改写
        assertTrue(cfg.contains("temperature(0.4)"),
                "strictChatClient 的温度应为 0.4：它的调用方要复述'抑郁 62%'这类数字");
    }

    /** baseUrl 结尾不能带 /，否则会拼出 //v1/chat/completions */
    @Test
    @DisplayName("baseUrl 末尾的斜杠会被去掉")
    void baseUrlTrailingSlashStripped() throws IOException {
        String cfg = read(MAIN.resolve("config").resolve("AiConfig.java"));
        assertTrue(cfg.contains("endsWith(\"/\")"), "baseUrl 结尾的 / 必须去掉，否则拼出双斜杠");
        assertFalse(cfg.contains(".baseUrl(baseUrl)"),
                "不能把原始 baseUrl 直接交给 OpenAiApi —— 要先去掉末尾斜杠");
    }

    /**
     * 树洞的模型调用必须把本轮用户消息放进 messages。
     *
     * <p>这是 2026-11 迁移时踩过的坑：Spring AI 的 ChatClient 在只调
     * {@code .messages(history)} 而不带本轮 user 时，会抛
     * {@code userText cannot be null or empty unless messages are provided and
     * contain Tool Response message}。异常被 catch 吞成兜底文案，
     * 学生看到的是"我暂时没接上话"，而接口一直 200 —— 从外部完全看不出故障。
     */
    @Test
    @DisplayName("树洞调用带上了本轮用户消息（否则 Spring AI 抛 userText cannot be null）")
    void treeHolePassesUserMessage() throws IOException {
        String svc = read(MAIN.resolve("service").resolve("AiService.java"));
        assertTrue(svc.contains("callDeepSeek(SYSTEM_PROMPT, history, message)"),
                "多轮对话必须把本轮 message 传给模型，不能只传历史");
        assertTrue(svc.contains("new org.springframework.ai.chat.messages.UserMessage(userMessage)"),
                "messages 列表末尾必须挂上本轮用户消息");
        assertTrue(svc.contains("userText cannot be null"),
                "应保留那条事故注释：后来的人看到 .messages() 的写法才不会再踩一次");
    }

    /** 危机词闸必须早于模型调用：纯字符串判断，不依赖模型可用性 */
    @Test
    @DisplayName("危机判定在调用模型之前完成，且不依赖网络")
    void crisisGateIsLocal() throws IOException {
        String svc = read(MAIN.resolve("service").resolve("AiService.java"));
        int gate = svc.indexOf("boolean crisis = containsCrisis(message)");
        int call = svc.indexOf("callDeepSeek(SYSTEM_PROMPT, history, message)");
        assertTrue(gate > 0, "找不到危机判定那一行，可能被改名了");
        assertTrue(call > 0, "找不到模型调用那一行，可能被改名了");
        assertTrue(gate < call, "危机判定必须写在调用模型之前 —— 否则危机话要先等模型回复");
        assertTrue(svc.contains("static boolean containsCrisis(String text)"),
                "containsCrisis 必须保持静态、无 IO：它是模型不可用时的兜底闸");
    }

    /** 六个智能体都不许再自己拼 HTTP 请求去调模型 */
    @Test
    @DisplayName("智能体不再手写 RestTemplate 调模型")
    void noHandWrittenHttp() throws IOException {
        String[] agents = {
                "service/AiService.java",
                "service/ReportService.java",
                "service/AiCounselService.java",
                "service/PlanAssistantService.java",
                "service/StaffHubService.java",
                "service/StaffAssistantService.java",
                "service/StageKnowledgeService.java",
                "service/AnnualReportService.java",
        };
        for (String rel : agents) {
            String src = read(MAIN.resolve(rel));
            assertFalse(src.contains("\"/chat/completions\""),
                    rel + " 仍在手写 /chat/completions 请求，应改用 ChatClient");
            assertFalse(src.contains("restTemplate.postForEntity"),
                    rel + " 仍在用 RestTemplate 调模型，应改用 ChatClient");
        }
    }
}