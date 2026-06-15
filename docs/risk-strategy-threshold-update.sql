-- 一次性脚本：库中已有 risk_strategy_config 时，Runner 不会覆盖，请按需执行以与当前默认阈值对齐。
-- 百分制：综合分归一化后与 alert_threshold/100、block_threshold/100 比较。

UPDATE risk_strategy_config SET block_threshold = 62, alert_threshold = 38 WHERE user_type = 'DEFAULT';
UPDATE risk_strategy_config SET block_threshold = 58, alert_threshold = 32 WHERE user_type = 'ELDERLY';
UPDATE risk_strategy_config SET block_threshold = 62, alert_threshold = 38 WHERE user_type = 'STUDENT';
UPDATE risk_strategy_config SET block_threshold = 60, alert_threshold = 42 WHERE user_type = 'FINANCE';
