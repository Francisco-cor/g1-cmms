import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    jacoco
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("net.ltgt.errorprone") version "5.2.0"
    id("com.diffplug.spotless") version "8.12.0"
    id("info.solidsoft.pitest") version "1.19.0"
}

group = "com.g1.cmms"
version = "0.7.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.modulith:spring-modulith-bom:2.2.0")
    }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("io.micrometer:micrometer-registry-otlp")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-session-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jspecify:jspecify:1.0.0")
    implementation("com.bucket4j:bucket4j_jdk17-core:8.24.0")
    implementation("net.javacrumbs.shedlock:shedlock-spring:7.13.0")
    implementation("net.javacrumbs.shedlock:shedlock-provider-jdbc-template:7.13.0")
    implementation("dev.openfeature:sdk:1.23.0")
    runtimeOnly("org.postgresql:postgresql")

    errorprone("com.google.errorprone:error_prone_core:2.54.0")
    errorprone("com.uber.nullaway:nullaway:0.14.4")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation("net.jqwik:jqwik:1.10.2")
    testImplementation("com.networknt:json-schema-validator:3.0.9") {
        exclude(group = "org.junit.jupiter")
        exclude(group = "org.junit.platform")
    }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    pitest("org.pitest:pitest-junit5-plugin:1.2.3")
}

configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.junit.platform") {
            useVersion("6.1.3")
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-parameters")
    options.errorprone {
        option("NullAway:AnnotatedPackages", "com.g1.cmms")
        option("NullAway:JSpecifyMode", "true")
        error("NullAway")
        disable("MissingSummary")
    }
    if (name.contains("Test")) {
        options.errorprone.disable("NullAway")
    }
}

spotless {
    java {
        palantirJavaFormat()
        removeUnusedImports()
        formatAnnotations()
    }
}

tasks.withType<Test> {
    useJUnitPlatform {
        includeEngines("junit-jupiter", "jqwik")
    }
    finalizedBy(tasks.jacocoTestReport)
}

jacoco {
    toolVersion = "0.8.14"
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required = true
        html.required = true
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.jacocoTestReport)
    violationRules {
        rule {
            element = "PACKAGE"
            includes = listOf(
                "com.g1.cmms.workorders*",
                "com.g1.cmms.inventory*",
                "com.g1.cmms.preventive*",
                "com.g1.cmms.tenancy*",
                "com.g1.cmms.shared*"
            )
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.85".toBigDecimal()
            }
        }
    }
}

pitest {
    pitestVersion = "1.31.1"
    targetClasses = setOf(
        "com.g1.cmms.workorders.WorkOrderStateMachine",
        "com.g1.cmms.inventory.StockBalance",
        "com.g1.cmms.preventive.RruleScheduler"
    )
    targetTests = setOf(
        "com.g1.cmms.workorders.WorkOrderStateMachineTest",
        "com.g1.cmms.inventory.StockBalanceUnitTest",
        "com.g1.cmms.preventive.RruleSchedulerTest"
    )
    threads = 4
    outputFormats = setOf("HTML", "XML")
    timestampedReports = false
    mutationThreshold = 85
}

tasks.named("check") {
    dependsOn(tasks.jacocoTestCoverageVerification)
}
