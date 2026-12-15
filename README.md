# Prenotazione Scarico · 卸货预约平台

快递员/承运商在线预约卸货时段，仓库人工确认并按看板收货。设计方案见 Claude 文档《Prenotazione Scarico — 卸货预约平台设计方案》。

## 当前进度（第一期骨架）

| 已完成 | 说明 |
| --- | --- |
| 数据库结构 | `drizzle/0000_init.sql`：主体、地点、卸货口、营业时间、关闭日、时长规则、预约规则、承运商、预约、状态日志、异常、用户、通知日志 |
| 按上午 / 下午预约（2026-12-01 起） | 承运商只选「上午」或「下午」（上午 = 13:00 前的收货时间，下午 = 13:00 起；有午休就按午休分），这段时间内随时到。每个仓库每个半天最多 5 个预约（管理端「每个时段最多预约」可改），"待确认"也占位，驳回 / 取消的让出位置；同一仓库同一天的预约排队写入（数据库锁），不会超。以前按准确时间约的预约不动，按开始时间算进上午或下午。迁移 `0010_half_day_slots` 去掉了原来的「同一卸货口时间不可重叠」约束 |
| 基础数据 | 6 个主体 → 5 个地点（0 BMS 与 3 SAN FILIPPO 共用一个），每地 1 个卸货口，周一至周五 9:00–18:00，意大利法定节假日 |
| 预约引擎 | `src/lib/booking/service.ts`：检查车型装得下、查上午 / 下午还剩几个位置、创建预约（并发安全）、状态流转、取消截止时间；「没来」在半天结束后才能记 |
| 邮件 | 阿里云企业邮箱 SMTP；意/英模板，不含司机个人信息 |
| ERP 接口 | `src/lib/orders/validator.ts`：预留订单校验接口，当前默认放行 |
| 接口 | `GET /api/health`、`/api/entities`、`/api/booking-days`、`/api/availability`；`POST /api/bookings`；`GET/DELETE /api/manage/<token>` |
| 部署 | Dockerfile + docker-compose（应用、PostgreSQL、Caddy 自动 HTTPS、每日备份） |
| 快递端预约向导 | 首页即向导：选主体 → 车型与货量 → 日期与时段 → 联系信息 → 确认提交；意/英双语，手机优先 |
| 快递端自助管理 | 邮件中的专属链接 `/b/<token>`：查看状态、在截止时间前取消 |
| 隐私告知 | `/privacy` 草稿，待补充公司信息 |
| 测试 | 31 个测试，含真实 PostgreSQL 上的并发抢同一时段 |

| 仓库端 `/magazzino` | 员工登录；待确认队列（确认/驳回并邮件通知，驳回须填原因，超过 4 小时未处理标红）；当日看板（到场 → 开始卸货 → 完成，迟到 30 分钟可记爽约）；按仓库隔离权限；每 30 秒自动刷新 |

| 管理端 `/magazzino/admin` | 管理员：各仓库名称、地址、收货时间（可分段，如午休）、预约规则；关闭日；各车型最大货量和卸货时长；收货主体的公司全称与启用状态；员工账号（临时密码、重置密码、重置二次验证）；操作记录。仓库主管：管理自己仓库的关闭日 |
| 二次验证 | 所有员工首次登录时用 Google/Microsoft Authenticator 绑定，之后每次登录需输入 6 位动态码 |

| 报表 | 管理端「Report」（管理员看全部，仓库主管看自己的仓库）：请求量、准时率、爽约率、确认用时、码头等待；每日车次；星期 × 小时热力图；各车型实际卸货时长与预约时长对比（偏长时提示调整「Durate」）；承运商表现（经常迟到/缺席会标出）；按主体统计；导出 CSV（Excel 可直接打开，含个人信息，仅限内部使用） |
| 修改密码 | `/magazzino/account`：员工自己修改密码，其他设备自动退出登录 |

| 门店网页端 `/negozio`（CASA&TE Negozio，2026-12-02 第 0 阶段） | 门店的人用自己的账号登录（Addetto 店员 / Responsabile 店长；Ufficio acquisti 采购部能看所有店），电脑、平板、手机都能用，意大利文。Oggi（本周 DETERSIVO 清单截止、办公室回复、上次订单）、Ordini passati、Richieste、Personale（店长给本店加店员、停用、新密码、重置两步验证、每个账号开关两步验证（关掉的只用密码登录，2026-12-15 迁移 0025）、看操作记录；管理员在「Utenti」也能开关，包括自己的账号）。管理员在 `/negozio/login` 登录就留在门店网页（在 `/magazzino/login` 登录进仓库，两边互有链接）；管理员在 Personale 可以把店员升为店长 / 降回店员（「Rendi responsabile / Rendi addetto」），其他角色在 Utenti「Modifica ruolo e accesso」改。所有 `/api/store/*` 都带 `?store=`，在 `src/app/api/store/handler.ts` 统一检查只能看自己的店。账号：管理端「Utenti」或 `create-user --role store_manager --stores 3`。设计见 claude.ai「门店端采购系统 · 设计方案」 |

| 和采购系统对接 `/api/erp/*` | 采购系统（CASA&TE 采购系统）用密钥 `ERP_API_TOKEN` 调用：按订单号查预约（订单号写在承运商填的文字里也认得）；采购部替打电话的司机、或登记发货时直接选时间（不受承运商的提前一天 16:00 截止限制，只要还没过的时间；直接「已确认」，填了承运商邮箱就发确认信）；确认收货一次走完 到场 → 卸货 → 完成；**拒收**（新状态 `refused`「Respinta allo scarico」，必须写原因，原因同时记在异常记录里，卸货口时段放出来）。程序只能改到场 / 卸货 / 完成 / 拒收 / 取消 / 爽约，确认或驳回预约请求还是仓库在平台上做。密钥由 `deploy/install.sh` / `deploy/update.sh` 第一次运行时生成并显示一次，之后在 `.env` 里 |

## 目录

```
drizzle/              SQL 迁移（数据库结构的唯一来源）
src/db/               Drizzle 类型定义、连接、迁移、基础数据
src/lib/scheduling/   时长规则、空闲时段计算（纯函数）
src/lib/booking/      预约创建与状态流转
src/lib/mail/         邮件模板与发送
src/app/              Next.js 页面与 API
tests/                单元测试与数据库集成测试
```

## 本地开发

需要 Node 22 和 PostgreSQL 16。

```bash
npm install
cp .env.example .env          # 改 DATABASE_URL 指向本地数据库
npm run db:setup              # 建表 + 基础数据
npm run dev                   # http://localhost:3000
```

测试（集成测试会清空 `TEST_DATABASE_URL` 指向的库，请用单独的测试库）：

```bash
TEST_DATABASE_URL=postgres://postgres@localhost:5432/scarico_test npm test
```

## 部署到 Aruba 服务器

前提：Aruba 云服务器（Ubuntu），能 SSH 登录；DNS 里已加 A 记录 `prenota` → 服务器公网 IP。

SSH 登录服务器后执行：

```bash
sudo apt-get install -y git
sudo git clone https://github.com/TEA-CoderR/Prenotazione_Scarico.git /opt/prenotazione-scarico
cd /opt/prenotazione-scarico && sudo ./deploy/install.sh
```

脚本会：安装 Docker → 打开 80/443 端口 → 询问域名、发信邮箱密码、Turnstile 密钥（都可以先留空）并自动生成数据库密码 → 检查 DNS → 构建并启动 → 创建第一个管理员（显示临时密码）。可以重复执行，不会覆盖已有设置。

**服务器上已有网站或 VPN 占用 80/443 端口时**，脚本会自动识别：不启动自带的 Caddy，应用只在本机 `127.0.0.1:3010` 上开放，由现有的 nginx 转发（模板见 `deploy/nginx-prenota.conf`，适用于 Cloudflare 代理 + 8443 源站端口的方式）。

之后的设置修改：`sudo nano /opt/prenotazione-scarico/.env`，再执行 `sudo docker compose up -d`。

**更新到最新版本**：`cd /opt/prenotazione-scarico && sudo ./deploy/update.sh`（数据库迁移自动执行）。

### 人机验证（Cloudflare Turnstile）

预约表单最后一步有人机验证，防止程序批量占位。免费，需要一个 Cloudflare 账号（域名不必托管在 Cloudflare）：

1. Cloudflare 控制台 → Turnstile → 添加站点，域名填 `prenota.casa-te.com`，模式选 Managed。
2. 把 Site Key 填到 `.env` 的 `TURNSTILE_SITE_KEY`，Secret Key 填到 `TURNSTILE_SECRET_KEY`，然后 `docker compose up -d`。

两个都留空则不启用验证（仅用于本地开发）。Cloudflare 无法连接时，系统会拒绝提交（宁可拒绝也不放行）。

### 测试平台（staging）

门店端的新功能先在测试平台上试，再上正式平台：`sudo ./deploy/staging.sh [分支]`（同一台服务器，自己的数据库，`127.0.0.1:3011`，不发邮件、不连采购系统；内存或硬盘不够会停下不装）。用 `deploy/nginx-prenota.conf` 发布成 `staging.<域名>`。

### 备份

`backup` 容器每天把数据库导出到服务器的 `./backups/`，保留 30 天。请再定期把这个目录复制到服务器以外的位置（如 Aruba 备份服务或公司 NAS），否则服务器损坏时备份也会一起丢失。

**异地备份到公司 Synology**（不另花钱）：服务器上 `sudo ./deploy/backup-to-nas.sh "<NAS 的公钥>"` 建一个只能读 `backups/` 的用户，NAS 每天用 rsync 拉一份（步骤写在脚本开头）。每月在测试平台上恢复一次最新备份，证明备份能用。

恢复：`docker compose exec -T db pg_restore -U scarico -d scarico --clean < backups/scarico-YYYY-MM-DD.dump`
