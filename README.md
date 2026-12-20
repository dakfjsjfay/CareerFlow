# CareerFlow-AI 智能求职助手

智能应用开发大赛参赛作品 —— 赛题 3/C：自然语言对话式简历生成与精准投放系统。

**产品理念**：不只是生成简历，而是帮助用户持续提高求职匹配度 —— 从简历生成到智能求职闭环。

## 业务闭环

```
① 自然语言对话建档（多轮对话 · 信息抽取 · 缺失追问）
② AI 简历生成（结构化档案 · 版本管理 · PDF/Word 导出）
③ JD 岗位精准匹配（岗位解析 · 技能矩阵 · 可解释评分）
④ AI 反向优化（差距发现 · 追问补充 · 真实经历改写 · 版本迭代）
⑤ 投递管理与反馈（模拟投递 · 状态追踪 · 主动提醒 · 反馈回流）
                        ↑ 反馈回流，驱动下一轮优化
```

## 技术栈

| 层 | 技术 |
|---|---|
| 前端 | Vue 3 + Vite + TypeScript + Element Plus + Pinia + Axios + ECharts |
| 后端 | Java 17 + Spring Boot 3 + MyBatis-Plus + JWT |
| 数据库 | MySQL 8 |
| AI | DeepSeek V4 API（仅后端调用） |
| 部署 | Docker Compose |

## 目录结构

```
├── frontend/    # Vue 前端
├── backend/     # Spring Boot 后端（模块化单体）
├── database/    # init.sql 建表 / seed.sql 模拟岗位数据
├── docs/        # 设计文档（开发唯一依据）
│   ├── requirements.md        需求与 MVP 范围
│   ├── architecture.md        系统架构
│   ├── database.md            数据库设计（17 表 + 状态机 + 提醒规则）
│   ├── api.md                 API 接口契约
│   ├── acceptance.md          功能验收标准
│   ├── development-plan.md    分工与 14 天排期（纵向切片）
│   └── decision-record.md     决策记录与已知限制
└── CLAUDE.md    # 项目开发规范
```

## 三个技术亮点

1. **简历智能完整度雷达**：教育/技能/项目/经历等维度完整程度，补充后自动更新，缺失信息自动追问
2. **JD 差距可视化与证据追溯**：每项岗位技能都能看到匹配状态、原始经历证据与 AI 判断理由，点击差距项直接发起追问
3. **简历版本与投递反馈分析**：每次生成保留版本，投递关联版本，反馈统计驱动下一轮优化

## 快速开始

### 本地开发

前置：JDK 17、Maven 3.9、Node 20、MySQL 8。

1. 复制 `.env.example` 为 `.env`，填写 `DB_PASSWORD`、`DEEPSEEK_API_KEY`
2. 建库与迁移：`database/init.sql` → `database/migration/` 下 V2_0…V5_2 按序执行 → `database/seed.sql`（执行顺序见 [docs/database.md](docs/database.md) §迁移记录）
3. 启动后端：`cd backend && mvn spring-boot:run`（8080，监听所有网卡）
4. 启动前端：`cd frontend && npm install && npm run dev`（5173）
5. 打开 http://localhost:5173 ；免登录 AI 对话体验 http://localhost:5173/ai-demo

### 局域网访问（评审用另一台设备）

开发服务器已监听所有网卡，`/api` 由 Vite 在服务端代理到后端的 8080，因此另一台设备只访问 5173 即可。

- 查本机 IP：`ipconfig`（例如 172.20.10.13）
- 另一台设备打开：`http://172.20.10.13:5173/ai-demo`
- 前提：两台设备在同一局域网；Windows 防火墙需放行 Node 的 5173 端口（首次运行选"允许访问"）

### Docker Compose 部署（正式地址）

需要一台已安装 Docker 的机器（本仓库不包含 Docker 运行时）。

1. `.env` 中补齐 `JWT_SECRET`（≥32 字符），`WEB_PORT` 可选（默认 8088，避开本地开发的 8080）
2. 根目录执行 `docker compose up -d --build`
3. 打开 `http://<部署机IP>:8088/ai-demo`

MySQL 数据卷为空时，容器会按 01→10 顺序自动执行建表、V2_0…V5_2 迁移与种子数据；已有数据库升级仍按 [docs/database.md](docs/database.md) 手工执行迁移。
