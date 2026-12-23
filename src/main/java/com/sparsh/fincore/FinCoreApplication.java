package com.sparsh.fincore;

import com.sparsh.fincore.auth.LoginLockoutProperties;
import com.sparsh.fincore.ratelimit.RateLimitProperties;
import com.sparsh.fincore.transfer.DemoDepositProperties;
import com.sparsh.fincore.transfer.WalletLimitProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({DemoDepositProperties.class, WalletLimitProperties.class, RateLimitProperties.class, LoginLockoutProperties.class})
public class FinCoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinCoreApplication.class, args);
    }
}
