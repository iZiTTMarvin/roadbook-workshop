package com.nmu.tripassistant.agent.dto;

public record WeatherDay(
        String date,
        String weather,
        String temperature,
        boolean rainy,
        String clothing
) {
}
