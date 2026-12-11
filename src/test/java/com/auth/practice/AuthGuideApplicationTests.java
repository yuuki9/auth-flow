package com.auth.practice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
		"jwt.secret=test-secret-key-must-be-at-least-256-bits-long-for-hs256",
		"spring.datasource.url=jdbc:h2:mem:authguide;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
		"spring.datasource.driver-class-name=org.h2.Driver",
		"spring.jpa.hibernate.ddl-auto=create-drop"
})
class AuthGuideApplicationTests {

	// [왜?] @MockBean은 Spring Boot 3.4에서 deprecated → @MockitoBean으로 교체.
	@MockitoBean
	private StringRedisTemplate stringRedisTemplate;

	@Test
	void contextLoads() {
	}

}
