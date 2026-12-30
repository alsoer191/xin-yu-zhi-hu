# xin-yu-zhi-hu

心语智护 —— 基于 SpringBoot + Vue3 + Spring AI 的心理评测系统

## 项目简介

- 多智能体协调工作，防止乱答题目，多维度表格动态分配自适应题目
- 心理教师端、学生端、辅导员端互相配合
- 各端配对智能体解决对应需求：学生倾诉、辅导员教学、心理老师管理等

## 项目文档

- [系统说明书](系统说明书.md)
- [数据库脚本目录](sql/)
- [部署脚本目录](deploy/)
- [演示效果】(docs/)

## 项目版本 / 配置

- **JDK**：17
- **Spring Boot**：3.5.14
- **构建工具**：Maven，带 Maven Wrapper（`mvnw` / `mvnw.cmd`）
- **关键依赖**：Spring Web、Spring Security、Spring AI 1.0.0-M6（OpenAI 兼容，接 DeepSeek）、MyBatis-Plus 3.5.17、jjwt 0.13.0、Lombok、MySQL 驱动
- **编译插件**：继承 Boot 父工程按 Java 17 编译，`maven-compiler-plugin` 中额外配置 Lombok 注解处理器
- **前端**：Vue 3.5.42、Vite 8.2.2、Element Plus 2.14.6、Pinia 4、vue-router 5.3.1、ECharts 6；`engines.node` 要求 Node ^22.18.0 或 ≥24.12.0

## 快速开始

### 1. 数据库

- 在 MySQL 中创建 `db_xinyu_zhi_hu` 数据库，并导入 `sql/` 目录下的建表与初始数据脚本（或使用 `deploy/` 下的脚本）

### 2. 后端配置

- 复制 `src/main/resources/application-local-example.yml` 为同目录下的 `application-local.yml`
- 在 `application-local.yml` 中填写本地数据库密码、JWT 密钥（≥32 字节）、DeepSeek API Key
- `application-local.yml` 已写入 `.gitignore`，不会上传到仓库；也可以改用环境变量 `DB_PASSWORD`、`JWT_SECRET`、`DEEPSEEK_API_KEY` 注入
- 用 IDEA 打开项目根目录，确认 JDK 为 17，运行 `XinyuZhiHuBackendApplication`（端口 8080）

### 3. 前端

```bash
cd frontend
npm install
npm run dev
