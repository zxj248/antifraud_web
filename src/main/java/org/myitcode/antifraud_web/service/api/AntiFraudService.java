package org.myitcode.antifraud_web.service.api;

import org.myitcode.antifraud_web.dto.req.FraudRequest;
import org.myitcode.antifraud_web.dto.resp.FraudResponse;

public interface AntiFraudService {
    /**
     * 核心反诈分析方法
     * @param request 包含文本、音频、图片及上下文的请求对象
     * @return 反诈分析结果
     */
    FraudResponse analyzeRisk(FraudRequest request);
}