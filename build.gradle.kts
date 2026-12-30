plugins {
    java
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.native.build.tools)
}

group = "dev.slne.surf"
version = "1.0.2"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation(libs.spring.boot.starter.webflux)
    implementation(libs.spring.boot.starter.webclient)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.caffeine)

    testImplementation(libs.spring.boot.starter.webflux.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

listOf(tasks.compileJava, tasks.compileTestJava).forEach { task ->
    task {
        options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-Werror"))
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.processTestAot {
    enabled = false
}

tasks.bootJar {
    archiveFileName = "surf-authserver.jar"
}

graalvmNative {
    binaries.named("main") {
        imageName = "surf-authserver"
        buildArgs.addAll("--enable-native-access=ALL-UNNAMED", "-O3")
        buildArgs.addAll(providers.gradleProperty("pgo").map(::listOf).orElse(emptyList()))
    }
}
