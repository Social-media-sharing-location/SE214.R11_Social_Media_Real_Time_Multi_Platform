package com.socialapp.auth.reset;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;
@Configuration
public class PasswordResetConfig {
    @Bean public Clock passwordResetClock() { return Clock.systemUTC(); }
}
