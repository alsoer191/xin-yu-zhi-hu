package com.psy.xinyuzhihu.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Spring AI 装配 —— 项目里所有"调模型"的地方都从这里拿 {@link ChatClient}。
 *
 * <h3>为什么手工建 Bean 而不是用 spring-ai 的自动装配</h3>
 * 自动装配读的是 {@code spring.ai.openai.*} 这一组键，而本项目的凭据在
 * {@code app.ai.deepseek.*}（历史原因：最早是手写 RestTemplate 调的，后来
 * 树洞、报告、会诊、适配方案、总助手、阶段推荐六个智能体都复用它）。
 * <ul>
 *   <li>改配置键要同时改 {@code application.yml}、生产机上的
 *       {@code application-prod.yml}，还要确认改完的机器上真的覆盖到了 ——
 *       漏一处就是"本地好、线上哑"，而 AI 挂了的表现是"回复兜底文案"，
 *       接口依然 200，最难发现的一类故障。</li>
 *   <li>两套键并存时，自动装配会按 {@code spring.ai.openai.api-key} 去建一个
 *       指向默认地址（api.openai.com）的模型；谁不小心调了它，请求就会带着我们的
 *       DeepSeek key 打到 openai.com 去 —— 既调不通，又把凭据发给了一个不相关的域名。</li>
 * </ul>
 * 所以 pom 里显式排掉了 {@code spring-ai-spring-boot-autoconfigure}，模型 Bean 在这里手工建。
 * <b>代价是升级 Spring AI 时要自己核对 {@link OpenAiApi.Builder} 的 API 变化</b>，
 * 换来的是一处装配、一处配置、一个能一眼看懂的调用入口。
 *
 * <h3>为什么走 OpenAI 协议而不是 spring-ai-deepseek</h3>
 * DeepSeek 的接口就是 OpenAI 的 {@code /v1/chat/completions}。走 OpenAI 通道意味着
 * 将来换成火山方舟、阿里百炼、任何一家 OpenAI 兼容的服务商，只改 yml 里的
 * {@code base-url} 与 {@code model} 两个值，不动一行 Java。
 *
 * <h3>两套 ChatClient</h3>
 * <ul>
 *   <li>{@code chatClient}（默认）—— 陪伴类：树洞对话。temperature 0.7，话说得柔和些。</li>
 *   <li>{@code strictChatClient} —— 结构化类：报告、会诊、适配方案、总助手、
 *       阶段推荐。这些的输出要么要解析 JSON、要么要引用具体数字，
 *       temperature 0.4，越稳越好。</li>
 * </ul>
 * 两套共用同一个 {@link OpenAiChatModel}（同一份凭据、同一个 base-url），
 * 差别只在默认温度与 output-token 上限，可以通过 {@code .options(...)} 再覆盖。
 *
 * <p>⚠️ 这两个 Bean 只是"装配"。真正的兜底（失败了说什么、返回什么）在各调用方，
 * 不要以为挂了 ChatClient 就有了兜底。
 */
@Configuration
public class AiConfig {

    /**
     * 构建 ChatClient 用的模型。
     *
     * @param apiKey         DeepSeek 的 key（app.ai.deepseek.api-key）
     * @param baseUrl        API 根地址，末尾会自动补 /v1，所以这里填写不带 /v1 的值
     *                       （例如 https://api.deepseek.com）
     * @param model          模型名（deepseek-chat）
     * @param timeoutSeconds 读超时。非流式生成慢的时候要 10~30s，太短会误杀正常回复；
     *                       报告类一次要生成上千字，所以默认 60s 而不是 Spring AI 默认的 10s。
     */
    @Bean
    public OpenAiChatModel openAiChatModel(
            @Value("${app.ai.deepseek.api-key}") String apiKey,
            @Value("${app.ai.deepseek.base-url}") String baseUrl,
            @Value("${app.ai.deepseek.model}") String model,
            @Value("${app.ai.deepseek.timeout-seconds:60}") int timeoutSeconds) {

        // ⚠️ baseUrl 必须去掉末尾的 / 再交给 OpenAiApi：它自己会拼 "/v1/chat/completions"，
        //    多一个斜杠会拼出 "//v1/chat/completions"。多数网关能容忍，少数（含 DeepSeek 的
        //    某些边缘节点）会直接 404，而这时的报错信息里看不出是斜杠的问题。
        String normalized = baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;

        // ⚠️ 不要在这里传 /v1：OpenAiApi 的默认路径已经是 /v1/chat/completions，
        //    写 "https://api.deepseek.com/v1" 会拼成 /v1/v1/chat/completions。
        // 超时挂在 OpenAiApi 的 RestClient 上（M6 里 OpenAiChatModel.Builder 没有
        // restClientBuilder，那个方法在 1.0.0 正式版才有 —— 升级时若编译不过，就是这里）。
        //
        // 用 JdkClientHttpRequestFactory + HttpClient 显式设两段超时：连接 5s（连不上就别等），
        // 读 timeoutSeconds（非流式生成慢时要 10~30s，报告类一次上千字，太短会误杀正常回复）。
        // 不自己造连接池：造池要处理 SSL 上下文与回收，出问题时的排查成本远高于收益。
        java.net.http.HttpClient httpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        org.springframework.http.client.JdkClientHttpRequestFactory requestFactory =
                new org.springframework.http.client.JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(normalized)
                .apiKey(apiKey)
                .restClientBuilder(org.springframework.web.client.RestClient.builder()
                        .requestFactory(requestFactory))
                .build();

        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(model)
                        .temperature(0.7)
                        // 树洞回复 2~5 句，2000 够；报告/会诊会自己覆盖成更大的值
                        .maxTokens(2000)
                        .build())
                .build();
    }

    /**
     * 陪伴类对话（树洞）：温度高一点，话更像人说。
     *
     * <p>系统提示词由调用方每轮传入，不在这里固化 —— 树洞的提示词里有危机应对规则，
     * 它必须和 {@code AiService.containsCrisis} 那层字符串闸门放在同一个文件里，
     * 改一边时另一边能看见。
     */
    @Bean
    public ChatClient chatClient(OpenAiChatModel openAiChatModel) {
        return ChatClient.builder(openAiChatModel).build();
    }

    /**
     * 结构化类调用（报告 / 会诊 / 适配方案 / 总助手 / 阶段推荐）。
     *
     * <p>温度压到 0.4：这些输出要么要被 {@code ObjectMapper} 解析成 JSON，
     * 要么要复述"抑郁 62%"这种具体数字。温度高时模型爱改写数字、爱加解释性小标题，
     * 前者让结论失真，后者让 JSON 解析失败（哪怕只是前后多了一句"好的，以下是…"）。
     */
    @Bean
    public ChatClient strictChatClient(OpenAiChatModel openAiChatModel) {
        return ChatClient.builder(openAiChatModel)
                .defaultOptions(OpenAiChatOptions.builder()
                        .temperature(0.4)
                        .build())
                .build();
    }
}