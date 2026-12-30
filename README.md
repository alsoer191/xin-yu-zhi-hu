# xin-yu-zhi-hu

心语智护（基于SpringBoot+Vue3+SpringAI的心理评测系统）

多智能体协调工作，防乱答题目，多维度表格动态分配自适应题目；

心理教师端-学生端-辅导员端互相配合

各端配对智能体解决对应需求，学生倾诉，辅导员教学，心理老师管理.....

项目	版本 / 配置

JDK	17

Spring Boot	3.5.14（parent）

构建工具	Maven；项目的 mvnw / mvnw.cmd 是空壳（只有 1 字节，用不了），直接用 IDEA 自带 Maven 或本机 Maven

关键依赖	MyBatis-Plus 3.5.17、jjwt 0.13.0、Spring AI 1.0.0-M6、Lombok、MySQL 驱动（版本由 Boot 管理）

编译插件	Boot 父工程统一设定 Java 17；maven-compiler-plugin 里额外配了 Lombok 注解处理器（annotationProcessorPaths），只影响 Lombok 生成代码，不影响 JDK 版本

前端	Vue 3.5.42、Vite 8.2.2、Element Plus 2.14.6、Pinia 4、ECharts 6；engines.node 要求 Node ^22.18.0 或 ≥24.12.0（你本机 24.16.0，符合）使用前需npm install
