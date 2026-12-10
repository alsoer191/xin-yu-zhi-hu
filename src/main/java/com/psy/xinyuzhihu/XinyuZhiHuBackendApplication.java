package com.psy.xinyuzhihu;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 心语智护 —— 大学生心理健康多维筛查与智能干预平台（后端启动类）。
 *
 * <p>@MapperScan 写在启动类上而不是给每个 Mapper 加 @Mapper：
 * 11 张表意味着 11 个接口，逐个体标注迟早漏一个，而漏掉的症状是
 * 「启动正常、运行到该接口才报 NoSuchBeanDefinition」，出现在演示路径上就很尴尬。
 * 扫包一次性覆盖。
 */
@SpringBootApplication
@MapperScan("com.psy.xinyuzhihu.mapper")
public class XinyuZhiHuBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(XinyuZhiHuBackendApplication.class, args);
    }

}
