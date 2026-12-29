# plugin-freekill

> FreeKill（新月杀）服务器管理插件 —— UDP 查询 + 容器主 pty 控制台 + 配置文件/日志。

[![Test](https://github.com/hakiGithub/plugin-freekill/actions/workflows/build.yml/badge.svg)](https://github.com/hakiGithub/plugin-freekill/actions/workflows/build.yml)
[![Java](https://img.shields.io/badge/Java-17-blue)](https://openjdk.org/projects/jdk/17/)
[![Node.js](https://img.shields.io/badge/Node.js-18%2B-339933)](https://nodejs.org/)
[![GamePlatform SDK](https://img.shields.io/badge/GamePlatform%20SDK-1.0.0-6f42c1)](https://central.sonatype.com/artifact/io.github.hakigithub/gpm-plugin/1.0.0)

FreeKill（新月杀）游戏服务器管理插件，为 [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager) 提供概览、控制台、玩家、房间、拓展包、服务器配置与日志管理。

本插件面向 **[freekill-asio](https://github.com/Qsgs-Fans/freekill-asio)**（C++17 主流服务端），**不面向** `Qsgs-Fans/FreeKill` 内置的旧 Qt 服务端（官方已标注不推荐用于联机部署）。

## 目录

- [基本信息](#基本信息)
- [功能特性](#功能特性)
- [环境要求](#环境要求)
- [快速开始](#快速开始)
- [部署](#部署)
- [配置说明](#配置说明)
- [设计与实现](#设计与实现)
- [开发指南](#开发指南)
- [项目结构](#项目结构)
- [已知限制](#已知限制)
- [相关链接](#相关链接)
- [贡献](#贡献)
- [许可证](#许可证)

## 基本信息

| 项 | 值 |
|---|---|
| `plugin.id` | `plugin-freekill` |
| `gameCode` | `freekill` |
| 插件版本 | `1.0.0` |
| 平台登记状态 | 开发中（核心流程已在容器环境实测，部分边界待覆盖，详见[已知限制](#已知限制)） |
| 通信路线 | **UDP `fkGetDetail` + 控制台 stdin（`docker attach`）+ 配置文件 + 日志文件** |
| REST 前缀 | `/api/plugin/freekill/` |
| 前端开发端口 | `3103` |

## 功能特性

### 管理菜单（7 项）

菜单由 `FreekillExtension.getMenus()` 声明（`requireInstance=true`，需指定实例）：

| 菜单 | 路由 | 说明 |
|---|---|---|
| 概览 | `/dashboard` | 运行状态、UDP 查询的在线人数与容量、客户端最低版本要求、控制台通道自检、在线玩家与房间摘要 |
| 控制台 | `/console` | 受白名单保护的控制台命令下发、历史记录查询与通道自检 |
| 玩家管理 | `/players` | 在线玩家列表（兼容新旧输出格式）、踢出、封禁、解封、临时封禁、封 IP、重置密码、全服广播、玩家档案 |
| 房间 | `/rooms` | 房间列表（兼容新旧输出格式）、解散房间、房间内广播、`stat` 运行统计 |
| 拓展包 | `/packages` | 包列表、安装、启用/禁用、升级、删除、同步包清单（`syncpkgs`）与热重载配置（`reloadconf`） |
| 服务器配置 | `/settings` | 读写 `freekill.server.config.json` 并热重载、UDP `fkGetDetail` 排障探测 |
| 日志 | `/logs` | 应用日志、容器 stdout/stderr（段错误崩溃栈只在此处）、日志文件清单与结构化关键事件筛选 |

### 平台扩展集成

- **`InstanceInfoProvider`（ADR-0017）**：通过 UDP `fkGetDetail` 提供在线人数与容量。查询失败返回 `null` 表示"本次不可知"，由主平台用存量值兜底而不落库——**绝不返回 0**，以区分"真没人"和"查不到"。

## 环境要求

### 构建环境

- JDK 17+、Maven 3.8+、Node.js 18+
- 本仓库为独立聚合 POM（不继承 `gpm-parent`）。构建依赖全部从 Maven Central 解析：
  `io.github.hakigithub:gpm-plugin:1.0.0`（`provided`，传递包含 `gpm-api`）以及 Spring Boot 3.2.5 BOM，
  无需预先在本地安装平台父 POM 或 SDK。

### 运行环境

- 已部署的 [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager)（平台后端需能通过 SSH 管理目标主机，并可直接访问实例的查询端口 UDP）。
- 目标主机已安装 Docker / Docker Compose，且可拉取 `firfe/freekill:0.1.14`（仅 `amd64`）。
- 宿主机需安装 `util-linux`（提供 `script` 命令）用于分配伪终端。
- 实例容器必须启用 `tty: true` 与 `stdin_open: true`（见[部署](#部署)）。

## 快速开始

### 构建与测试

前端产物输出到 `frontend/dist`，Maven 在 `prepare-package` 阶段自动复制到 JAR 的 `ui/` 目录：

```powershell
# 1. 运行后端单元测试
mvn test

# 2. 构建前端
Push-Location frontend
npm install
npm run build       # 可选类型检查：npm run typecheck
Pop-Location

# 3. 打包插件 JAR
mvn clean package -DskipTests
```

**构建产物**：`plugin-freekill-core/target/plugin-freekill-core-1.0.0.jar`。

### 持续集成

仓库内置两条互不干扰的工作流：

- **单元测试 CI（[`.github/workflows/build.yml`](.github/workflows/build.yml)，工作流名 `test`）**：push 到 `main`/`master`、提交 Pull Request 时自动触发，只从 Maven Central 解析 GamePlatform SDK 并执行 `mvn -B clean test`；**不构建前端、不打包 JAR、不上传任何产物**，推送 `v*` tag 也不会触发。
- **手动打包 JAR（[`.github/workflows/release.yml`](.github/workflows/release.yml)，工作流名 `release`）**：只在 Actions 页面手动 `Run workflow` 触发，用于功能积累一批后打包看效果。流程包含前端构建、`mvn -B clean package` 与 `plugin.properties`/`ui/index.html`/`Plugin-Id` 校验；产物只上传到该次 Actions 运行页的 **Artifacts**（名称 `plugin-freekill-jar`，保留 30 天）供下载测试，**不会创建或上传到 GitHub Release**。

下载 Artifact 后放入主平台 `game_platform_manger/backend/plugins/`（或用 `scripts/deploy-plugin.sh` 热部署），即可在「插件扩展台」加载。

## 部署

### 部署模板要求

`getDeployConfigs()` 只声明 `docker-compose`（`FreekillDeployConfig`）。模板有三个**硬性要求**：

| 要求 | 缺失后果 |
|---|---|
| `tty: true` + `stdin_open: true` | 控制台基于 GNU readline 阻塞读取 stdin；缺少 TTY/stdin 时，踢人、封禁、广播、房间与拓展包管理全部失效 |
| 同时映射 `<端口>:9527`（TCP）**和** `<端口>:9527/udp` | 缺少 UDP 映射时在线人数将永远显示"未知" |
| `workingDir: /app` | freekill-asio 的数据路径均为相对路径，必须从工作目录运行 |

其他部署注意事项：

- **镜像版本**：默认使用社区镜像 `firfe/freekill:0.1.14`（上游官方没有提供 Docker 镜像；该社区仓库没有 `latest` 标签，**必须钉死版本号**）。镜像仅支持 `amd64`。
- **宿主机依赖**：宿主机需安装 `util-linux`（提供 `script` 命令）用于分配伪终端。
- **端口取值范围**：freekill-asio 对 `-p` 传入非法端口（`<1024` 或 `>65535`）不会报错，而是随机选一个端口监听。插件侧与部署变量已做拦截和说明，切勿绕过。

### 手动部署

将构建出的 `plugin-freekill-core-1.0.0.jar` 复制到主平台 `game_platform_manger/backend/plugins/`，启动平台即可在「插件扩展台」加载。

### 热部署（免重启后端）

在主平台仓库（`game_platform_manger`）的 Git Bash 中执行：

```bash
PLUGIN_ID=plugin-freekill JAR_NAME=plugin-freekill-core-1.0.0.jar \
  bash scripts/deploy-plugin.sh --skip-build \
    --jar "D:/program/ai/gpm-workspace/plugin-freekill/plugin-freekill-core/target/plugin-freekill-core-1.0.0.jar"
```

## 配置说明

### 部署变量

部署向导读取 `FreekillDeployConfig` 声明的变量（均可在向导中覆盖）：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `PORT` | `9527` | 服务器端口；同时用于 TCP 与 UDP 映射（非法值会被拦截） |
| `IMAGE_REPO` | `firfe/freekill` | 服务端镜像仓库 |
| `IMAGE_TAG` | `0.1.14` | 服务端镜像标签（必须钉死版本，社区镜像无 `latest`） |
| `TZ` | `Asia/Shanghai` | 容器时区 |
| `CONTAINER_NAME` | `freekill` | 容器名（多实例部署时请使用不同名称） |

### 服务器配置

- 服务器配置文件为 `freekill.server.config.json`，由「服务器配置」页读写，保存后调用 `reloadconf` 热生效；**不触发**包清单 md5 重算，不会踢人。
- 「服务器配置」页提供 UDP `fkGetDetail` 排障探测，可直连 `host:port/udp` 区分"服务端未监听"与"compose 未映射 UDP"。

## 设计与实现

### 通信路线与取舍

调研结论是 **"UDP 查询 + 控制台 stdin + 配置文件 + 日志文件"四件套**，不模拟游戏客户端协议，也不自建 Lua 桥：

| 用途 | 通道 | 端口 / 依据 |
|---|---|---|
| 在线人数、容量、客户端版本要求、服务器描述/图标 | UDP `fkGetDetail` | 默认 `9527/udp`；`server_socket.cpp` 内建、无鉴权、无副作用（**必须直连 UDP，`ssh -L` 只转发 TCP**） |
| 踢人/封禁/广播/房间/拓展包/热重载 | 控制台 stdin | 宿主执行 `script` + `docker attach` 注入容器主 pty（readline 同步命令循环） |
| 服务器配置读写 | 文件 + `reloadconf` | `freekill.server.config.json` 修改后热生效，无需重启且不触发包清单重算 |
| 日志与崩溃排查 | 文件 + 容器日志 | `freekill.log`（滚动日志）与容器 stdout（段错误栈只在容器日志里） |

#### 为什么不用其他通道

- **CBOR 客户端协议（9527/tcp）**：需模拟完整登录握手、semver 区间与无文档的包 md5 计算，维护成本极高。
- **内建 Admin HTTP（默认 9000）**：端口硬编码、无鉴权、CORS 为 `*` 且仅部分版本存在，暴露公网风险大。
- **直连 SQLite（`users.db`）**：服务端持有长事务锁（易 `SQLITE_BUSY`），且外部修改不会刷新服务端内存缓存；改包库还会绕过 `refreshMd5()` 导致全服客户端 md5 校验失败。
- **自建 Lua HTTP 桥**：改 `packages/` 会触发包 md5 重算并踢出玩家，且需长期跟随上游 Lua API 维护。

### 控制台下发的实现细节（真机 E2E 实测）

FreeKill 服务端是容器主进程，stdin 属于容器主 pty。新起 `docker exec` 进程无法接入正在运行的服务端 stdin，因此插件在宿主机执行：

1. 启动 `script -q -c 'docker attach <容器名>' /dev/null` 分配伪终端并 attach 到容器主 pty。
2. 向该 pty 写入单条命令，轮询输出直到出现 `"Running command:"` 且末尾重新出现提示符 `fk-asio> `（表示同步命令处理完毕）。
3. 发送 `Ctrl-P Ctrl-Q` 让 `docker attach` 正常分离。

关键约束：

- **绝不能关闭 stdin 等 EOF**：EOF 会被 readline 当作 `Ctrl-D`，导致服务端正常退出并触发容器重启。
- 命令、容器名等以 `bash -c` 的**位置参数**传入并做 POSIX 单引号转义，不拼进脚本正文。
- 每次调用短暂 attach 并按实例加锁串行，避免仪表盘、玩家、房间并发轮询争抢同一个 pty。
- 输出由 spdlog 带 `Shell[I]` 线程前缀打印，解析器剥前缀、剥离 ANSI 转义序列并过滤非 Shell 线程噪声；空结果显式识别 `No online player.` / `No running room.`。

### 安全设计：命令注入防护（最高优先级）

FreeKill 玩家名由玩家自行注册，而服务端 `shell.cpp` 会把 `kick`/`ban`/`msg` 参数直接拼进命令行。若玩家注册名为 `"x\nquit"`，普通踢人操作就会关服。插件设置四道防线：

1. **标识符白名单**：`^[\w\u4e00-\u9fa5-]{1,32}$`，换行、空格、引号、`;`、反引号、`$`、`|` 等全部在字符集之外（`FkCommandGuard`）。
2. **控制字符显式拒绝**：二次拦截换行与不可见控制字符，并给出可诊断错误信息。
3. **广播文本净化**：剔除 `\r\n` 与全部控制字符、压缩空白并限制 200 字以内。
4. **命令动词白名单**：控制台仅允许管理类动词，**不含 `quit` / `crash`**（关服必须走平台实例生命周期）。

所有拒绝逻辑均有单元测试覆盖，测试断言被拒命令**不会到达宿主机命令执行器**。

### 输出兼容与解析容错

- **控制台输出双格式兼容**：`lsplayer` / `lsroom` 在新旧版本间格式不同（旧版 `1 , "名字"`，新版 `名字 {id:12, ...}`），解析器两者皆认。解析失败返回 `unknown=true` 而非 0，严格区分"命令通道失败（null）"、"真空列表（空输出）"与"无法解析"。
- **UDP 裸数组容错**：`fkGetDetail` 返回 `[最低版本, 图标, 描述, 容量, 在线人数, 回显]` 无字段名的位置数组，上游插入字段会导致整体错位。解析器只取前 5 项、少于 3 项判为不可用、第 5 项非数字时将在线人数置 `null` 并返回警告，任何异常格式都不抛异常、不猜数字。

## 开发指南

### 前端开发调试

```powershell
Set-Location frontend
npm run dev    # http://localhost:3103，/api 代理到主平台 http://localhost:8080
```

dev 模式下通过 `?instanceId=<实例ID>` 指定目标实例；Wujie 模式下由主应用注入上下文（hash 路由）。

### 前后端路由对齐门禁

`FreekillExtensionTest` 会直接读取并解析 `frontend/src/router/index.ts`，与 `getMenus()` 的路由 path 做集合比对。**只改前端路由而不同步改 Java 菜单声明会导致 `mvn test` 失败**（前端目录不存在时该用例自动跳过，不阻塞纯后端构建）。

## 项目结构

```text
plugin-freekill/
├── pom.xml                                # 独立聚合 POM（无 parent，依赖由 Maven Central 解析）
├── plugin-freekill-core/                  # PF4J 插件后端
│   └── src/
│       ├── main/java/com/gameplatform/plugin/freekill/
│       │   ├── FreekillPlugin.java        # PF4J 入口
│       │   ├── FreekillExtension.java     # 7 项菜单与 compose 部署声明
│       │   ├── controller/                # REST 控制器（前缀 /api/plugin/freekill）
│       │   ├── deploy/                    # FreekillDeployConfig
│       │   ├── exception/                 # 统一异常响应
│       │   ├── extension/                 # ExtensionClient 玩家档案模型
│       │   ├── service/                   # 控制台/UDP/玩家/房间/拓展包/配置/日志/仪表盘服务
│       │   └── util/                      # AnsiStripper、FkCommandGuard 命令白名单校验
│       ├── main/resources/plugin.properties
│       └── test/                          # 单元测试（含命令注入防护与路由对齐测试）
└── frontend/                              # Vue 3 + Vite + Element Plus 子应用（端口 3103）
```

## 已知限制

1. **服务端与客户端版本强绑定**：`AuthManager::checkVersion()` 用 semver 区间硬校验客户端版本，升级服务端后旧版客户端会被直接拒绝连接。升级前请先广播通知并备份，插件概览与配置页会展示最低客户端版本要求。
2. **社区镜像滞后于上游**：默认社区镜像版本低于上游最新 release 且仅支持 `amd64`。如需最新版本，可基于官方静态二进制自行构建镜像（安装 `lua5.4` 与 `ca-certificates`，工作目录 `/app`），并在部署向导中修改 `IMAGE_REPO` / `IMAGE_TAG`。
3. **拓展包写操作会踢人**：`install` / `remove` / `enable` / `disable` / `upgrade` / `syncpkgs` 都会触发 `refreshMd5()`，导致未开始房间的玩家被立即踢出、已开始房间提示版本过期。插件前端常驻警示并要求二次确认，后端强制校验请求体 `confirmKick=true`；官方核心包禁止禁用/删除。`reloadconf` 不触发 md5 重算，不会踢人。
4. **房间参数由客户端创建时决定**：模式、人数上限、密码都在玩家客户端"创建房间"界面设置，服务端没有单房间配置项，插件只能查看（`lsroom`）、解散（`killroom`）与房内广播。
5. **房间事件无日志**：`freekill.log` 不记录建房/拆房/进出房事件，只能轮询 `lsroom` 获取当前状态（登录/登出/封禁/启动等关键事件支持日志筛选）。
6. **仅支持容器 TTY 形态控制台**：控制台依赖宿主机 `script` 命令与 `docker attach`（裸机 systemd 无 TTY 形态未适配）。有玩家在线时的非空 `lsplayer`/`lsroom` 行格式依据 `shell.cpp` 源码实现并有单测覆盖，真机满员场景仍建议抽样复核；`tempmute`（禁言）因上游参数签名跨版本不一致暂未实现。

## 相关链接

- [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager) —— 宿主平台
- [GamePlatform Plugin SDK 1.0.0](https://central.sonatype.com/artifact/io.github.hakigithub/gpm-plugin/1.0.0) —— Maven Central 上的插件 SDK
- [插件登记表](https://github.com/hakiGithub/game_platform_manager/blob/main/docs/plugins.md) —— 各插件仓库与通信路线索引
- [freekill-asio](https://github.com/Qsgs-Fans/freekill-asio) —— 上游服务端
- [FreeKill 调研笔记](https://github.com/hakiGithub/game_platform_manager/blob/main/.scratch/plugin-research-2026-12/03-freekill.md)

## 贡献

欢迎提交 Issue 或 Pull Request。提交前请确保：

- `mvn -B clean test` 全部通过；
- 修改菜单或路由时，`getMenus()` 与 `frontend/src/router/index.ts` 保持严格一致；
- 涉及控制台命令的改动必须经过 `FkCommandGuard`，并补充注入防护测试。

## 许可证

本仓库暂未附带 `LICENSE` 文件，默认保留所有权利。
