package com.psy.xinyuzhihu.config;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateDeserializer;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalTimeSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;

/**
 * JSON 时间格式：序列化仍走 ISO-8601，反序列化放宽到几种常见写法。
 *
 * <h3>为什么需要这个类</h3>
 * 排班页的"自定义时段"曾经连弹三遍「请求数据格式有误」（见 优化.md 的第 12 条）。
 * 那个错误来自 {@code HttpMessageNotReadableException}，而它的原始原因八成是
 * 某处把时间多带了毫秒/秒（{@code "14:00:00.000"}）或少了前导零（{@code "9:00"}）——
 * 这些写法在 {@code LocalTime} 的默认 ISO 解析器下全部失败，而用户看到的只有一句
 * 什么都不说的"格式有误"。
 *
 * <p>与其在前端逐个把字符串修干净，不如在**边界**上宽容一点：
 * <ul>
 *   <li>时间接受 {@code 9:00} / {@code 09:00} / {@code 09:00:00} / {@code 09:00:00.000}；</li>
 *   <li>日期接受 {@code 2026-11-12} / {@code 2026-11-12 00:00:00}（带时间的按日期截断）；</li>
 *   <li>日期时间接受 ISO 里带 {@code T} 或带空格的两种写法。</li>
 * </ul>
 *
 * <p>⚠️ 只放宽**输入**，不改变输出：{@code write-dates-as-timestamps: false} 与
 * application.yml 的 jackson 段保持原样，前端 {@code new Date(value)} 解析的仍是 ISO。
 * 用 {@code Jackson2ObjectMapperBuilderCustomizer} 而不是自己 new 一个 ObjectMapper ——
 * 后者会顶掉 Spring Boot 对 ObjectMapper 的全部自动配置，SecurityConfig 里注入的那个
 * 也就跟着变了，等于绕过 yml 里的 time-zone 设置。
 */
@Configuration
public class JacksonConfig {

    /** 日期时间：ISO 的 T 分隔与 JDBC 的空格分隔都认 */
    private static final DateTimeFormatter DATE_TIME =
            new DateTimeFormatterBuilder()
                    .appendPattern("yyyy-MM-dd")
                    .optionalStart().appendLiteral('T').optionalEnd()
                    .optionalStart().appendLiteral(' ').optionalEnd()
                    .appendPattern("HH:mm")
                    .optionalStart().appendPattern(":ss").optionalEnd()
                    .optionalStart()
                    .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
                    .optionalEnd()
                    .toFormatter();

    private static final DateTimeFormatter DATE =
            new DateTimeFormatterBuilder()
                    .appendPattern("yyyy-MM-dd")
                    .optionalStart().appendLiteral('T').optionalEnd()
                    .optionalStart().appendLiteral(' ').optionalEnd()
                    .optionalStart().appendPattern("HH:mm")
                    .optionalStart().appendPattern(":ss").optionalEnd()
                    .optionalEnd()
                    .toFormatter();

    /** 时间：{@code H:mm} 与 {@code HH:mm(:ss(.SSS))} 都认，前导零可有可无 */
    private static final DateTimeFormatter TIME =
            new DateTimeFormatterBuilder()
                    .appendPattern("[H][HH]:mm")
                    .optionalStart().appendPattern(":ss").optionalEnd()
                    .optionalStart()
                    .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
                    .optionalEnd()
                    .toFormatter();

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer xinyuTimeCustomizer() {
        return builder -> {
            JavaTimeModule module = new JavaTimeModule();
            module.addSerializer(LocalTime.class, new LocalTimeSerializer(DateTimeFormatter.ofPattern("HH:mm")));
            module.addSerializer(LocalDate.class, new LocalDateSerializer(DateTimeFormatter.ISO_LOCAL_DATE));
            module.addSerializer(LocalDateTime.class,
                    new LocalDateTimeSerializer(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            module.addDeserializer(LocalTime.class, new LocalTimeDeserializer(TIME));
            module.addDeserializer(LocalDate.class, new LocalDateDeserializer(DATE));
            module.addDeserializer(LocalDateTime.class, new LocalDateTimeDeserializer(DATE_TIME));

            builder.modules(module);
            builder.serializationInclusion(JsonInclude.Include.ALWAYS);
            builder.featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            // 前端多传一个字段不该让整个请求 400 —— 这类"多余字段"在联调期天天发生
            builder.featuresToDisable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        };
    }
}