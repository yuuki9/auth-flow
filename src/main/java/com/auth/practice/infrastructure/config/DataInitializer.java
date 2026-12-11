package com.auth.practice.infrastructure.config;

import com.auth.practice.domain.user.User;
import com.auth.practice.domain.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

// [보안] 테스트 계정을 무조건 만들면 운영 DB에도 알려진 비밀번호 계정이 생긴다.
//        → app.seed-test-user=true 일 때만 실행한다. (로컬/데모 전용)
//        application.yaml 기본값은 false, 실행 예: SEED_TEST_USER=true ./gradlew bootRun
@Component
@ConditionalOnProperty(name = "app.seed-test-user", havingValue = "true")
public class DataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (userRepository.findByEmail("test@example.com").isEmpty()) {
            User user = User.create(
                    "test@example.com",
                    passwordEncoder.encode("password123"),
                    "테스트 사용자"
            );
            userRepository.save(user);
            // [보안] 비밀번호는 로그에 남기지 않는다. 로그는 수집·보관되는 데이터다.
            log.info("개발용 테스트 사용자 생성: test@example.com (seed-test-user=true)");
        }
    }
}
