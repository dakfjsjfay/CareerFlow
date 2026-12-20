package com.team.resume;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * CareerFlow-AI 智能求职助手 后端启动类
 */
@SpringBootApplication
@MapperScan({"com.team.resume.mapper", "com.team.resume.auth.mapper",
        "com.team.resume.chat.mapper", "com.team.resume.profile.mapper",
        "com.team.resume.resume.mapper", "com.team.resume.resume.draft.mapper",
        "com.team.resume.resume.edit.mapper", "com.team.resume.job.mapper",
        "com.team.resume.matching.mapper", "com.team.resume.optimization.mapper",
        "com.team.resume.application.mapper", "com.team.resume.company.mapper",
        "com.team.resume.rpa.mapper"})
public class CareerFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(CareerFlowApplication.class, args);
    }
}
