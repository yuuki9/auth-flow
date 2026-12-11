plugins {
	java
	// [왜?] 3.5.11-SNAPSHOT → 3.5.11(정식 버전)으로 고정.
	//        SNAPSHOT은 같은 커밋을 다시 빌드해도 다른 아티팩트가 받아질 수 있고,
	//        스냅샷 저장소가 정리되면 빌드 자체가 불가능해진다(재현성 없음).
	id("org.springframework.boot") version "3.5.11"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.auth.practice"
version = "0.0.1-SNAPSHOT"
description = "OAuth 2.0, JWT, OpenID Connect 현업 수준 학습 프로젝트"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(17)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-web")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-data-redis")
	runtimeOnly("org.postgresql:postgresql")
	implementation("io.jsonwebtoken:jjwt-api:0.12.6")
	runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
	runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.12.6")
	implementation("me.paulschwarz:spring-dotenv:4.0.0")

	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.security:spring-security-test")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testRuntimeOnly("com.h2database:h2")
}

tasks.withType<Test> {
	useJUnitPlatform()
	testLogging {
		events("passed", "skipped", "failed")
	}
}
