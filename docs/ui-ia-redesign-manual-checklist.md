# UI IA 重排 · 免登录浏览 · JCEF 惰性化 集成验收清单(loop-20261026-ui-ia-redesign / WP81)

- 日期:2026-10-27
- 规格:`docs/superpowers/specs/2026-10-26-ui-ia-redesign-design.md`(题库页方案 A / 门控翻转 / 题面图标化 / JCEF 惰性化)
- 结论速览:后端+前端全量自动化门禁全绿(Kotlin 118 类 889 测 / 前端 29 文件 266 测,zip 28,307,388 B ≈ 27.0 MB);runIde 沙箱(IU-2026.2)免登录 30 秒链路实测通过(IDE 启动→题库列表可见 ≈11s,含每日一题横幅);首屏压缩 9 项断言经真浏览器(chrome-devtools MCP 驱动,页面=沙箱真实 webview,数据=沙箱真实端点)全过;回归端点 9 组全过;IDE 内物理点击「题库行→题面工具窗」「真机登录态」「编辑器浮动栏渲染」留人工(§C)。CDP 直驱 JCEF 通道两参数(`ide.browser.jcef.remoteDebuggingPort`/`ide.browser.jcef.cmd_line.append`)均不被 2026.2 远程 CEF 架构消费(§A 取舍记录)。

## 0. 全量门禁结果(2026-10-27 实测,1.10.0 版本号下)

| 门禁 | 命令 | 结果 |
|---|---|---|
| Kotlin | `./gradlew clean test check buildPlugin` | BUILD SUCCESSFUL;**118 测试类 889 tests / 0 failures / 0 errors / 0 skipped**(test-results XML 逐类聚合);detekt + ktlint 过;zip 产物 `build/distributions/codequest-1.10.0.zip`(**28,307,388 bytes ≈ 27.0 MB**) |
| 前端 | `cd frontend && npm run test && npm run build` | 29 文件 **266 tests 全过**(12.96s);vite build 成功(2.17s) |

> 取证注记(如实):clean 全量跑的 gradle 控制台日志因输出文件被 `clean` 任务连带删除而丢失(教训见经验沉淀);以三重独立证据还原——①产物在(test-results 119 XML→118 类聚合 889/0/0、zip 已生成)②增量重跑 `./gradlew test check buildPlugin` BUILD SUCCESSFUL in 13s(4 executed 含 detekt/ktlint 重跑过、其余 up-to-date)③XML 聚合零失败。测试数与 WP80 基线(889/118)一致,本轮零新增 Kotlin 测试(纯验收 WP)。

## A. 30 秒免登录开题时间线(沙箱实测,runIde IU-2026.2,localStorage 零登录态) 🤖半自动

沙箱前提:本轮 JCEF 持久缓存(`system/jcef_cache`)leveldb 仅 `cq-theme` 一个键(主题自检,非用户态)——无 `cq-problems-onboarded`、无任何平台 token,「全新用户免登录」前提成立;全程零登录操作。

| 时点(wall clock) | 事件 | 距 IDE 启动 |
|---|---|---|
| 20:53:00.819 | `./gradlew runIde` 发起(gradle 装配 28.6s,不计入插件体验) | — |
| 20:53:29.382 | IDE 进程启动(idea.log 首行) | 0s |
| 20:53:33.868 | CodeQuest 资源服务就绪 `CodeQuest resource server started on http://127.0.0.1:14447`,`/api/health` 200 | +4.5s |
| 20:53:38.497 | 题库 JCEF 创建+页面 JS 执行(CQBridge echo 探针往返 `[codequest.problems]`) | +9.1s |
| ≈20:53:40.5 | 题库列表可见(50 行渲染,首行 two-sum 两数之和) | ≈+11.1s |

「列表可见」时点推算依据:JCEF 内探针往返时刻(+9.1s)+ 同一资源服务真浏览器实测「导航开始→`.problems__row` 首行出现」=2008ms(平台清单+auth status+题库列表三请求全真实往返),合计 ≈11.1s,**30 秒目标内**(余量 ≈19s)。「可点开题面」:题面页 `/problem-view/?platform=leetcodecn&remoteId=two-sum` 同服务免登录渲染完整题面(标题/描述/题解列表/一键开刷/图标钮)✅;IDE 内「点击行→nav:openProblem→题面工具窗弹出」桥接链路由单测覆盖,IDE 内物理点击留人工(§C-1)。

**CDP 取舍记录(如实)**:上一任发现 `-Dide.browser.jcef.remoteDebuggingPort=9222` 不被消费;本轮换 `-Dide.browser.jcef.cmd_line.append=--remote-debugging-port=9222` 重启沙箱,JVM options 确认携带,但 `jcef version: remote_144.0.15.3416 | cmd args: [--no-proxy-server, --disable-gpu-process-crash-limit, --autoplay-policy=no-user-gesture-required, --disable-component-update]`(idea.log 实录)与 `cef_server.exe` 浏览器进程命令行均无调试端口——2026.2 远程 CEF 架构(Java↔cef_server 本地 socket)两条注入路径均失效。按预案退化为「端点时序+探针 tag+日志+真浏览器同源页面驱动」证据链,IDE 内物理交互留人工。

## B. 首屏压缩验证(真浏览器驱动沙箱 webview,✅自动化 9/9)

| # | 断言 | 结果 |
|---|---|---|
| 1 | OnboardingStrip 首显,文案逐字「浏览无需登录 · 点题目看题面 · 一键开刷生成工作区 · 提交时再登录」,localStorage 无 key | ✅(首显距导航 157ms) |
| 2 | ✕ 关闭→`cq-problems-onboarded="1"`→整页重载不再显 | ✅ |
| 3 | 账号区收为 1 按钮:`.account-menu .cq-popover__trigger` 唯一,文案「👤 账号 0/6」;首屏登录按钮 0 个 | ✅(改前 6 药丸) |
| 4 | 账号弹层内:6 平台行×登录钮+「刷新评分」(LeetCode/力扣/CodeForces/AtCoder/洛谷/HackerRank) | ✅(登录钮全部在弹层内,弹层外 0) |
| 5 | 知识点收弹层:首屏内联 chips 0 个;弹层内 72 chips(二分查找/动态规划/…) | ✅(改前 72 内联) |
| 6 | 高级筛选弹层可达:公司下拉含计数项(字节跳动 1107/华为 199/谷歌 1149/…) | ✅ |
| 7 | 评分设置弹层可达:3 input+显隐着色 chips | ✅(改前内联控件) |
| 8 | 状态下拉五档含新档「未通过(非AC)」;排序为正式下拉(默认/题号/难度/评分↑/评分↓) | ✅ |
| 9 | 平台下拉=全部 6 匿名平台(LeetCode/力扣/CodeForces/AtCoder/洛谷 Luogu/HackerRank),默认力扣(pickDefaultPlatform 显式优先),零登录可浏览;每日一题横幅在(今日 3963 构造恰好一条路径的网格 Easy,CN 真实数据) | ✅(行为变化:改前仅已登录平台+回落提示条) |

题面页(WP79)真浏览器验证:「一键开刷」文字主按钮保留;「加入间隔复习计划」「查看题目提示」为 aria-label 图标钮;缩放三钮在;完整题面+题解列表渲染 ✅。

## C. 留人工走查清单(📝留人工,需 IDE 内交互或真机登录态)

### C-1 IDE 内物理导航(桥接链路)
题库列表点击行→题面工具窗弹出并加载题面;每日一题横幅点击→打开今日题面;题库/竞赛/统计 tab 手动切换时浏览器按需创建(日志已证启动仅题库,切换时刻的实例创建建议肉眼确认任务管理器 cef_server 子进程数+1)。

### C-2 真机登录态(收藏写/提交/静默恢复)
真机登录力扣 CN:账号弹层徽标变 ✓/用户名出现;题面星标真实写收藏夹(1.9.0 留人工项顺延);真机提交+AC;登录过期后静默恢复(refresh);退出后账号弹层状态回落。未登录路径的 401 回滚/透传本轮已端点级验证(§D)。

### C-3 编辑器浮动栏四键渲染
开刷真实挑战并打开挑战文件:浮动栏四键出现(修改测试用例/提交测试/提交/全示例测试);WP74 已留人工的第四键行为同顺延。plugin.xml 四 action 注册+门控单测已过(§D 注)。

### C-4 亮/暗主题下弹层/图标钮观感
CqPopover 浮层与 SVG 图标钮(currentColor)在 IDE 亮/暗主题下的对比度肉眼走查(自动化仅断言 DOM/aria)。

## D. 回归矩阵(端点+UI 自动化,2026-10-27 沙箱 127.0.0.1:14447) ✅自动化

| # | 探测/断言 | 真实响应 |
|---|---|---|
| 1 | `GET /api/auth/status`(六平台) | 200,六平台全 loggedIn:false(免登录前提) |
| 2 | `POST /api/auth/refresh`(无 token) | 200 幂等返回登出态清单,无崩溃 |
| 3 | `GET /api/platforms` | 六平台 anonymousBrowse 全 true 透传 |
| 4 | `GET /api/daily-question?platform=leetcodecn` | 200 真实数据(2026-10-27/3963/构造恰好一条路径的网格/Easy) |
| 5 | `GET /api/review/today` | 200 空三分组(复习入口数据链路通;题面「加入复习」aria 图标钮在 §B) |
| 6 | `GET /api/favorites?platform=leetcodecn`(题单) | 200 学习计划清单(热题 100/LeetCode 75/面试经典 150 题/…) |
| 7 | `POST /api/favorite/toggle`(未登录) | 401 auth-expired(收藏写未登录路径,与 1.9.0 §A-2 一致) |
| 8 | `GET /api/problem/two-sum/hints?platform=leetcodecn` / `?platform=codeforces` | 前者 200 匿名 3 条真实提示;后者 404 unknown-platform(无能力平台) |
| 9 | `GET /api/problems?platform=codeforces`(匿名门控翻转对照平台) | 200 返回 50 行(首行 2277F),CF 匿名浏览过 |
| 10 | `GET /api/search?q=two`(本地搜索后端) | 200(沙箱库已缓存题目可检索);前端本地搜索子视图三 tab(平台题库/本地搜索/复习)切换+SearchPanel 挂载 ✅(真浏览器) |
| 11 | 编辑器浮动栏四键 | plugin.xml 注册在(EditTestCases/RunCloudTest/SubmitToOj/RunExamplesTest 四 action);渲染留人工(§C-3) |

> 沙箱收尾:IDE/cef_server 进程全杀净、端口撤销、runIde 临时 JVM 参数(`cmd_line.append`)已从 build.gradle.kts 还原未入提交。
