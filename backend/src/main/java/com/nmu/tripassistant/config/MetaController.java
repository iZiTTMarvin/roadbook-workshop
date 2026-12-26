package com.nmu.tripassistant.config;

import com.nmu.tripassistant.agent.llm.StructuredLlm;
import com.nmu.tripassistant.amap.AmapProperties;
import com.nmu.tripassistant.common.api.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/meta")
public class MetaController {

    private final AmapProperties amapProperties;
    private final StructuredLlm llm;

    public MetaController(AmapProperties amapProperties, StructuredLlm llm) {
        this.amapProperties = amapProperties;
        this.llm = llm;
    }

    @GetMapping("/amap")
    public ApiResult<Map<String, Object>> amap() {
        return ApiResult.ok(Map.of(
                "jsKey", amapProperties.getJsKey() == null ? "" : amapProperties.getJsKey(),
                "jsSecurityCode", amapProperties.getJsSecurityCode() == null ? "" : amapProperties.getJsSecurityCode(),
                "mock", !amapProperties.realEnabled(),
                "llmEnabled", llm.enabled(),
                "llmModel", llm.modelName() == null ? "" : llm.modelName()
        ));
    }
}
