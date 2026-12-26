package com.nmu.tripassistant.trip.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

public record CreateTripForm(
        @Size(max = 64, message = "目的地不超过 64 字") String destination,
        @Size(max = 16, message = "出发日期格式无效") String startDate,
        @Size(max = 16, message = "结束日期格式无效") String endDate,
        @Min(value = 1, message = "游玩天数至少 1 天") @Max(value = 14, message = "游玩天数最多 14 天") Integer days,
        @DecimalMin(value = "0", message = "预算不能为负数") @DecimalMax(value = "9999999", message = "预算超出上限") BigDecimal budgetLimit,
        @Size(max = 32, message = "同行结构不超过 32 字") String companions,
        @Size(max = 32, message = "节奏不超过 32 字") String pace,
        @Size(max = 32, message = "住宿档次不超过 32 字") String lodgingTier,
        @Size(max = 64, message = "饮食偏好不超过 64 字") String diet,
        @Size(max = 32, message = "交通方式不超过 32 字") String transport,
        @Size(max = 10, message = "必去景点最多 10 个") List<@Size(max = 64) String> mustSee,
        @Size(max = 2000, message = "自然语言描述不超过 2000 字") String naturalLanguage,
        @Pattern(regexp = "^(?i)(MULTI|SINGLE)?$", message = "模式仅支持 MULTI 或 SINGLE") String planMode
) {
}
