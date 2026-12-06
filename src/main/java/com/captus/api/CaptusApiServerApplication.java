package com.captus.api;

import com.captus.api.domain.chat.config.ChatAnalysisProperties;
import com.captus.api.domain.user.config.OauthProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@EnableConfigurationProperties({OauthProperties.class, ChatAnalysisProperties.class})
@SpringBootApplication
public class CaptusApiServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(CaptusApiServerApplication.class, args);
    }
}
