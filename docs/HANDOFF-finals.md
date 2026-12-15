# 决赛展示链路交接文档（2026-12-15 17:55 北京时间）

分支：`cursor/conversation-workbench-c1e5`（PR #1，未合并，请勿 force-push）
截止：2026-12-17 上午 演示链路必须可用。

## 一、已完成（按提交）
| 提交 | 内容 |
|---|---|
| c5516b4 | 引导模式默认接入 Agnes 图片/视频（免费 flash 模型），智谱 CogView-3-Flash / CogVideoX-Flash 备用 |
| 1ddf2f3 | 引导 方向→剧本→分镜 链路可完成；每 IP 限流；MiMo 输出额度 |
| 8f89b27 | 确认分镜后「导入分镜编辑页」，编辑页接入 Agnes/智谱分镜图与视频 |
| 6bdfff0 | 分镜视频接受本地 `/uploads` 参考图；RabbitMQ publisher confirm 代码内开启；修复双重 ack；未知项目风格不再阻塞；只读提示词框适配深色主题；预览成片支持本地视频 |
| 7a8f08b | 引导页列出「角色、道具与场景介绍」；编辑页「一键生成角色、道具与场景形象」及单个「按介绍生成形象/背景」；分镜图/视频提示词带入绑定资产描述；图片限流默认提高到 60/小时、600/天（视频 3/小时、40/天） |
| a29278e 及之后 | 交接文档 + 八仙过海备选素材清单 `backend/src/main/resources/guided-backup/eight-immortals/manifest.json`（尚未接入代码） |

测试（7a8f08b）：后端 305 通过（`AiStoryStudioServerApplicationTests.contextLoads` 在本地需排除），前端 type-check + 382 测试 + build 通过。

## 二、演示流程（已在本地实测）
引导选题（八仙过海/戚继光/苏轼，仅预设题目，评委不能自由输入）→ 选方向 → 剧本 → 分镜 → 确认分镜 → 列出角色/道具/场景介绍 → 导入分镜编辑页 → 一键生成角色/道具/场景形象（Agnes，约 2 分钟 19 张）→ 逐镜生成分镜图（10–20 秒/张）→ 生成分镜视频（Agnes，约 5–8 分钟/条，队列满会自动重试）→ 预览成片（有视频播视频，否则图片 3 秒）。

## 三、未完成任务（按优先级）

### 1. 本地备选方案兜底按钮（用户明确要求，最高优先级）
需求原话：生成过久/失败/评委不想等时，弹提示
「受限于预算和网络波动，照片视频生成时间可能过长或失败，您可以选择本地备选方案」
并显示按钮，点击后直接把本地准备好的素材显示上去。

建议实现：
- 素材：仓库里只有清单 `backend/src/main/resources/guided-backup/eight-immortals/manifest.json`（type/order/name/file/contentType，`label` 为「预生成/历史结果」）。素材文件本身（8 角色、8 道具、3 场景 PNG，4 张分镜图，1 条分镜视频 MP4）在 Google Drive：https://drive.google.com/file/d/1Pqw2BIcEpwdpmP27qEUg4usAT6L8xOja/view （aiboard-backup-assets-eight-immortals.tar.gz，约 35 MB）。接入时可压成 JPEG 放进 resources 或部署到服务器 `/var/lib/aiboard/uploads`，并让 manifest 的 file 字段对应。
- 后端：新增 guided-backup 服务，按 topicId 读取 manifest，解码后写入本地存储（`/uploads/...`），按名字匹配资产/按 order 匹配镜头，名字不匹配时按顺序/类型兜底，不得崩溃；提供单项套用与「全部套用」接口；写入时标记来源 预生成/历史结果，并让后续迟到的实时结果不覆盖（或忽略）。
- 前端（编辑页引导模式）：图片 pending 超过约 45 秒、视频超过约 90 秒、或失败时显示上述提示与「使用本地备选方案」按钮；引导面板常驻一个小链接供评委不想等时手动使用；套用后的缩略图加「预生成/历史结果」角标，历史记录同样标注。
- 无素材包的题目（戚继光、苏轼）不显示按钮或提示暂无备选；以后可按同格式补包。
- 测试用 mock；不要调用文本模型。

### 2. 小的 UI 问题
- 编辑页右上方引导横幅在深色主题下是浅蓝底深蓝字，看不清。
- 场景卡片下的「按介绍生成背景」按钮对应关系不够直观。

### 3. 重新部署到家宽服务器
- 公网：https://aiboard.xumy.org:9969/ ，当前部署的是 1ddf2f3（较旧）。
- 从 box 部署：`/workspace/ai-board-deploy/push-and-deploy.sh <git-rev>`；回滚：服务器 `~/aiboard-finals/rollback.sh` 或 `rollback-to-semifinal.sh`。
- 部署前确认服务器 `/etc/aiboard/finals.env` 的限流值；RabbitMQ confirm 已在代码内开启，无需额外配置。
- 演示账号 finals-demo，密码由用户自己保管（不在仓库、不在此文档）。

### 4. 已知但不处理的问题（用户确认：展示的是系统，画质是模型问题，过得去即可）
- Agnes 视频偶尔烧录字幕；部分图风格不一（写实 vs 工笔）；道具「铁拐」图不贴题。
- Agnes/智谱接口目前不真正上传参考图，仅在提示词中加入设定描述；真正的参考图方案等用户另给方案。

## 四、约束（必须遵守）
- 决赛保持引导模式：评委不能自由输入提示词、不能自由生成，只能按预设题目走；不只限八仙过海。
- 预生成素材必须标注「预生成/历史结果」。
- 主展示在分镜编辑页；对话页只做脑暴和参考，流程要从对话页走到编辑页。
- 不合并 PR #1；不 force-push、不改写历史。
- 任何 API key、密码都不能打印或提交；密钥通过环境变量 `AI_TEXTPROVIDERS_*`、Agnes/智谱 key 等注入。
- 文本模型预算很紧：DeepSeek 约 ¥7、MiMo 约 ¥9.5；默认 deepseek-flash，少量调用；不要用 deepseek-v4-pro；自动化测试全部 mock。
- 麻薯（MochiAni）只能参考 UI，不得复制品牌/素材。
