package com.psy.xinyuzhihu;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 脚手架自带的 contextLoads 测试，已停用。
 *
 * <p>为什么不用：@SpringBootTest 会拉起完整上下文，其中包含 DataSource。
 * 只要本机没有跑 SQL Server（换机器、评委复现、CI），`mvnw package` 就会失败，
 * 而失败原因与"代码是否有错"无关——是环境问题。让构建依赖一个必须手工准备的
 * 数据库实例，等于让构建结果不可复现。
 *
 * <p>计划里 R16 的结论是：**计分等纯逻辑测试写成纯 JUnit，不加 @SpringBootTest**。
 * 真正的回归覆盖在 {@code scoring} 包的测试里（反向计分全分支 + 三级流转），
 * 它们不碰数据库，所以随时可跑、结果稳定。
 *
 * <p>需要验证"上下文能否启动 + 数据源是否连得上"时，不靠这个测试，而是：
 * <pre>
 *   mvnw.cmd spring-boot:run
 * </pre>
 * 然后看启动日志里的 Tomcat started on port 8080 与 HikariPool-1 - Start completed。
 */
@Disabled("需要可用的 SQL Server 实例；上下文与数据源的连通性用 spring-boot:run 验证")
@SpringBootTest
class XinyuZhiHuBackendApplicationTests {

    @Test
    void contextLoads() {
    }

}
