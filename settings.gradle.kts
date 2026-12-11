// [왜?] 스냅샷 저장소를 제거했다. 모든 플러그인이 mavenCentral()의 정식 버전으로 해석된다.
//        (build.gradle.kts의 Spring Boot 버전도 정식 버전으로 고정)
pluginManagement {
	repositories {
		gradlePluginPortal()
		mavenCentral()
	}
}
rootProject.name = "spring-security-auth-guide"
