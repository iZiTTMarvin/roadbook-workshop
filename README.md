# 路书工坊 · 多智能体旅行助手

基于多智能体协作的智能旅行规划系统。后端通过有向状态图（StateGraph）编排意图路由、地理气象检索、行程编排、分档预算、约束审查等专职节点，结合高德地图工具与城市攻略库生成可落地的旅行路书；支持多轮自然语言局部微调、版本差异对比、地图路线展示，以及 Markdown / HTML / PDF 导出。

## 主要功能

- **多智能体协作规划**：意图路由（IntentRouter）→ 地理与天气采集（GeoWeatherCollector）→ 行程编排（ItineraryPlanner）→ 分档预算（BudgetAccountant）→ 约束审查（Critic）→ 持久化（Persist）
- **自反思回流与预算约束**：审查未通过时自动回流调整（最多 2 轮），支持住宿降档、优先免费景点、雨天切换室内场馆等策略
- **多轮对话与局部微调**：支持自然语言修改指定日期行程、保留未受影响天的安排、处理缺少目的地或预算等信息的澄清交互
- **事实锚定与优雅降级**：接入高德 POI、天气与驾车路径；未配置 Key 时自动使用内置 POI 数据与规则引擎，地图降级为可交互 SVG 投影
- **版本管理与导出**：保留历史版本与逐日 Diff 对比，支持导出 Markdown / HTML / PDF 路书
- **管理后台与对比实验**：用户管理、城市攻略库维护、Agent Trace 检索、Redis / LLM 配额查看，以及多智能体与单智能体基线（Single Agent Baseline）效果对比

## 技术栈

- **后端**：Java 17+、Spring Boot 3.4.5、Spring AI 1.0（OpenAI 兼容接口）、MyBatis-Plus、Sa-Token、WebSocket、Redis、Knife4j
- **前端**：Vue 3、TypeScript、Vite、Pinia、Element Plus、html2pdf.js、高德 JS API 2.0
- **存储与部署**：MySQL 8、Redis 7、Docker Compose

## 目录结构

```text
backend/            Spring Boot 后端源码与单元测试
frontend/           Vue 3 前端源码
sql/init.sql        MySQL 初始化脚本（Docker 首次启动自动执行）
docker-compose.yml  本地 MySQL / Redis 容器编排
.env.example        环境变量示例
```

## 快速开始

### 1. 启动 MySQL 和 Redis

```bash
docker compose up -d
```

MySQL 映射到本机 `3308` 端口（数据库 `trip_assistant`），Redis 为 `6379`。

### 2. 配置环境变量

复制或参考 `.env.example`。后端不会自动读取 `.env` 文件，可选择以下任一方式配置：

**方式 A：环境变量**

```bash
# Linux / macOS
export LLM_API_KEY=sk-your-key
export LLM_BASE_URL=https://api.deepseek.com
export LLM_MODEL=deepseek-chat
export AMAP_WEB_KEY=your-amap-web-service-key
export AMAP_JS_KEY=your-amap-js-api-key
export AMAP_JS_SECURITY_CODE=your-amap-js-security-code
```

```powershell
# Windows PowerShell
$env:LLM_API_KEY='sk-your-key'
$env:LLM_BASE_URL='https://api.deepseek.com'
$env:LLM_MODEL='deepseek-chat'
$env:AMAP_WEB_KEY='你的高德Web服务key'
$env:AMAP_JS_KEY='你的高德JS_API_key'
$env:AMAP_JS_SECURITY_CODE='你的高德JS_API安全密钥'
```

**方式 B：本地配置文件**

新建 `backend/src/main/resources/application-local.yml`（已在 `.gitignore` 中忽略）：

```yaml
spring:
  ai:
    openai:
      api-key: sk-your-key
      base-url: https://api.deepseek.com
      chat:
        options:
          model: deepseek-chat
trip:
  amap:
    web-key: 你的高德Web服务key
    js-key: 你的高德JS_API_key
    js-security-code: 你的高德JS_API安全密钥
```

项目默认不激活 `local` profile，使用此文件时需显式指定：

- `mvn spring-boot:run -Dspring-boot.run.profiles=local`
- `java -jar backend/target/trip-assistant-1.0.0.jar --spring.profiles.active=local`

> 所有 LLM 与高德 Key 均为可选：未配置 LLM Key 时使用确定性规则引擎；未配置高德 Key 时使用内置 Mock 数据。

| 变量 | 说明 |
| --- | --- |
| `LLM_API_KEY` / `LLM_BASE_URL` / `LLM_MODEL` | OpenAI 兼容接口配置（支持带或不带 `/v1` 后缀，自动规范化）。例：DeepSeek `https://api.deepseek.com` + `deepseek-chat` |
| `AMAP_WEB_KEY` | 高德「Web 服务」类型 Key，用于 POI、天气、驾车路径与行政区划查询 |
| `AMAP_JS_KEY` / `AMAP_JS_SECURITY_CODE` | 高德「Web 端 (JS API)」类型 Key 及安全密钥 `securityJsCode`，用于加载前端地图瓦片与路线 |

### 3. 启动后端

```bash
cd backend
mvn spring-boot:run
```

或打包后运行：

```bash
mvn clean package
java -jar target/trip-assistant-1.0.0.jar
```

接口文档：http://localhost:8080/doc.html

### 4. 启动前端

```bash
cd frontend
npm install
npm run dev
```

浏览器访问 http://localhost:5173

默认演示账号（首次启动自动初始化）：

- 普通用户：`demo` / `demo123`
- 管理员：`admin` / `admin123`

## 测试与构建检查

```bash
cd backend
mvn test

cd ../frontend
npx vue-tsc --noEmit
npm run build
```
