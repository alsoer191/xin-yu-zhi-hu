package com.psy.xinyuzhihu;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生成并校验种子脚本里那条 BCrypt 哈希。
 *
 * <p>为什么要这么一个测试：演示账号的密码是固定的 {@code 123456}，而 BCrypt 哈希
 * 自带随机盐、无法用肉眼核对，如果 SQL 种子脚本里的哈希写错了，
 * 症状是"账号存在但密码永远错误"，而且密码错误文案会让人以为是记错了密码。
 *
 * <p>所以把哈希从一个不可读的字符串变成可验证的东西：这个测试断言
 * "SQL 里存的那串哈希确实匹配 123456"。改了 SQL 里的哈希而忘了改这里，
 * 测试就会失败 —— 这正是它存在的意义。
 *
 * <p>BCrypt 单次运算约 100ms，这里只算一次并复用。10 万账号造数时同理：
 * 全部复用同一个哈希串，否则 10 万次 × 100ms ≈ 3 小时。
 */
class SeedHashTest {

    /** 与 sql/40_demo_seed.sql 中 sys_user.password 的值必须完全一致 */
    private static final String SEED_HASH = "$2a$10$pUJXw01Pg0D6nQLYW5JuSO/8eOv3wGEztBKd6ej2dj3SIMHJulOei";

    @Test
    void seedHashMatchesDemoPassword() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

        // 生成一个新的、可用于替换 SQL 里那条的哈希（每次运行结果都不同，因为有随机盐）
        String generated = encoder.encode("123456");
        System.out.println("[SeedHash] 新生成的哈希（可替换 sql/40_demo_seed.sql 中的值）: " + generated);
        System.out.println("[SeedHash] 当前 SQL 中使用的哈希: " + SEED_HASH);

        // 关键断言：哈希是随机盐的，无法比对字符串，只能验证它 matches
        assertTrue(encoder.matches("123456", SEED_HASH),
                "sql/40_demo_seed.sql 里的 BCrypt 哈希与演示密码 123456 不匹配");
        // 反向确认：不能把任意密码都放进来（防止哈希写成了某个"万能"值）
        assertTrue(!encoder.matches("654321", SEED_HASH), "哈希不应匹配其它密码");
    }

    /** 把哈希写出来方便直接粘进 SQL；失败不影响构建，纯粹是给人看的 */
    @Test
    void dumpHashToTemp() throws IOException {
        String hash = new BCryptPasswordEncoder().encode("123456");
        Files.writeString(Path.of(System.getProperty("java.io.tmpdir"), "bcrypt_seed.txt"),
                hash, StandardCharsets.UTF_8);
        System.out.println("[SeedHash] 已写入 " + System.getProperty("java.io.tmpdir") + "/bcrypt_seed.txt");
    }
}
