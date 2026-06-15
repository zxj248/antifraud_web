# 前端对接契约（Fraud / 安全报告 / 监护人通报）

统一说明：除特别标注外，**研判响应 `FraudResponse` 与报告内嵌结构**在 JSON 中多为 **snake_case**（由 `@JsonProperty` 固定）。外层 **`Result<T>`** 为 **camelCase**：`code`、`message`、`data`、`success`。

---

## 1. `FraudRequest`（Web `multipart/form-data`）

| 表单字段名（建议） | 类型 | 说明 |
|-------------------|------|------|
| `userId` | string | 已登录用户 ID（可选） |
| `sessionId` | string | 会话 ID |
| `deviceId` | string | 设备标识（移动端追踪建议传） |
| `text` | string | 文本 |
| `userRole` | string | 用户角色（与 `RiskStrategyUserTypeResolver` 一致）。**multipart** 推荐字段名 `userRole`（与 Java 属性一致）。**JSON**（如 `/analyze/mobile`）主键为 `user_role`，并兼容别名 `userRole`、`user_type`、`userType`（见 `FraudRequest` 注解） |
| `inputType` | string | 如 TEXT、IMAGE、AUDIO、VIDEO、FACE_IMAGE 等 |
| `sourceType` | string | 来源类型（可选） |
| `audioData` | file | 音频文件 |
| `imageData` / `image` / `file` | file | 图片（控制器对别名有兼容） |
| `videoData` / `video` | file | 视频 |
| `faceImage` | file | 人脸单图 |
| `faceFrames` | file[] | 多帧人脸（可重复字段名） |
| `deepfakeResult` | number | 深伪分值（可选） |
| `contextHistory` | string[] | 视 Spring 绑定方式，可能需多键或 JSON 串，以前端实测为准 |
| `behavioralContext` | string | 若为复杂对象需与后端约定格式 |

移动端 JSON 另支持：`audio_base64`、`image_base64`、`video_base64`、`face_image_base64_list` 等（见 `FraudRequest` 源码 `@JsonProperty`）。

---

## 2. `FraudResponse`（`data` 内，研判成功时）

| JSON 字段 | 说明 |
|-----------|------|
| `is_fraud` | 是否判定诈骗 |
| `risk_level` | 如 SAFE、HIGH、BLOCK |
| `confidence` | 模型置信度 |
| `dynamic_risk_score` / `accumulated_risk_score` | 动态分、会话累积分 |
| `suggestion` / `analysis_detail` / `brief_summary` | 建议、详情、摘要 |
| `input_transcript` / `model_reply` | 输入全文与模型回复切片 |
| `applied_risk_strategy` | 本次命中的策略键（如 DEFAULT、ELDERLY） |
| `intervention_level` / `intervention_actions` | 分级干预 T0–T3 与文案列表 |
| `trigger_guardian_alert` | 是否建议监护人侧强提醒（中高风险） |
| `guardian_notified` | 是否已调用监护人通报接口并成功（见下文） |
| `multimodal_pipeline_tags` | 多模态链路标签数组 |
| `session_id` | 会话 ID |
| `deepfake_*` | 深伪相关字段（见 DTO） |
| `rag_learning_item` | RAG 学习条目（内含中文 JSON 键名） |

---

## 3. `GET /api/auth/security-report`

**请求头**：`Authorization: Bearer <access_token>`

**响应**：`Result<SecurityReportResponse>`，`data` 结构示例（数值与条数为示例）：

```json
{
  "code": 200,
  "message": "操作成功",
  "success": true,
  "data": {
    "report_title": "安全监测报告",
    "report_version": "1.0",
    "generated_at": "2026-04-19T15:30:00",
    "user_block": {
      "user_id": "u_10001",
      "username": "zhangsan",
      "real_name": "张三",
      "guardian_phone": "13800000000",
      "risk_level": "MEDIUM",
      "total_risk_score": 42.5,
      "long_term_memory_count": 12
    },
    "capability_alignment": {
      "multimodal_fusion": "融合文本、图片 OCR、音频 ASR、视频抽帧、人像/多帧深伪及可选本地 TextCNN 初筛后，统一送入大模型判别。",
      "deep_learning": "深伪检测模型、TextCNN 话术初筛与远程大模型形成多级深度学习链路。",
      "high_risk_types": "重点覆盖 AI 合成语音/仿冒熟人、虚假投资理财、兼职刷单、虚假征信等话术场景（由大模型在正文中归类）。",
      "personalized_risk": "结合 Redis 会话短期累积分、MySQL 长期记忆与 risk_strategy_config 中按角色（老人/学生/财会等）配置的告警/阻断阈值。",
      "tiered_intervention": "接口返回 risk_level、intervention_level、intervention_actions，客户端映射弹窗、语音策略与流程阻断。",
      "guardian_linkage": "中高风险时 trigger_guardian_alert；生产环境在本服务查 guardian_phone 并记审计日志（dev 为 Mock）。可后续接短信网关。"
    },
    "high_risk_fraud_focus": [
      "AI 合成语音 / 熟人声纹仿冒",
      "虚假网络投资理财",
      "兼职刷单 / 任务返利",
      "虚假征信 / 注销校园贷等"
    ],
    "detection_stats": {
      "total_detections": 156,
      "high_or_block_in_recent_sample": 8,
      "recent_sample_size": 80
    },
    "recent_detections": [
      {
        "create_time": "2026-04-18T10:00:00",
        "session_id": "sess-abc",
        "risk_level": "HIGH",
        "risk_score": 72.3,
        "fraud_type_label_hint": "虚假投资理财",
        "input_preview": "对方称高收益理财…",
        "suggestion_preview": "检测到可疑行为…"
      }
    ],
    "recent_long_term_memories": [
      {
        "id": 1,
        "event_type": "RISK_EVENT",
        "summary": "用户曾接触刷单话术",
        "impact_score": 0.35,
        "event_timestamp": "2026-04-10T09:00:00",
        "device_id": "dev-001"
      }
    ],
    "defense_recommendations": [
      "任何「保本高收益」投资承诺均需通过官方应用或银行网点核实。",
      "涉及转账、屏幕共享、下载陌生 APK 的操作，默认先挂断再通过已知官方号码回拨核实。",
      "建议与监护人约定「安全词」，遇紧急借钱话术先二次确认身份。",
      "定期在「安全报告」中回顾近期 HIGH/BLOCK 记录，形成家庭防诈共识。"
    ],
    "visualization_hints": [
      "柱状图：对 recent_detections 按 risk_level 聚合计数。",
      "时间轴：以 create_time 为横轴展示 risk_score 折线或风险点。",
      "雷达图：结合用户画像五维心理分（需另调 /api/auth/profile）展示脆弱点。",
      "词云：对 input_preview 做脱敏后提取高频诈骗关键词（前端实现）。"
    ]
  }
}
```

失败时：`code` 非 200、`success: false`、`message` 为错误说明、`data` 可能为 `null`。

---

## 4. `POST /api/auth/guardian/notify`（一键通报监护人）

**请求头**：`Authorization: Bearer <access_token>`  
**请求体**（JSON，可省略）：`Content-Type: application/json`

```json
{
  "risk_level": "HIGH",
  "reason": "用户主动发起一键安全通报，请监护人协助核实。"
}
```

| 字段 | 必填 | 默认 |
|------|------|------|
| `risk_level` | 否 | `"HIGH"` |
| `reason` | 否 | `"用户主动发起一键安全通报，请监护人协助核实。"` |

**成功响应示例**：

```json
{
  "code": 200,
  "message": "操作成功",
  "success": true,
  "data": {
    "guardian_notified": true,
    "risk_level": "HIGH",
    "reason": "用户主动发起一键安全通报，请监护人协助核实。"
  }
}
```

`guardian_notified` 为 `false` 时表示未成功落「本地通报」：常见原因为用户未绑定 `guardian_phone`、找不到用户，或 dev 以外逻辑异常。（生产环境不再调用外置 HTTP 服务。）

---

## 5. 研判接口路径（备忘）

- Web 多模态：`POST /api/antifraud/analyze`（`multipart/form-data` + 可选 `Authorization`）
- 移动端 JSON：`POST /api/antifraud/mobile/analyze`；兼容别名 `POST /api/antifraud/analyze/mobile`（`application/json`）

详见 `FraudController`。
