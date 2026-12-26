package com.nmu.tripassistant;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@EnableAsync
@SpringBootApplication
@MapperScan({
        "com.nmu.tripassistant.user.mapper",
        "com.nmu.tripassistant.trip.mapper",
        "com.nmu.tripassistant.guide.mapper",
        "com.nmu.tripassistant.agent.trace"
})
public class TripAssistantApplication {

    public static void main(String[] args) {
        SpringApplication.run(TripAssistantApplication.class, args);
    }
}
