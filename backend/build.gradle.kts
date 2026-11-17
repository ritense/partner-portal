/*
 * Copyright 2026 Ritense BV, the Netherlands.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import community.flock.wirespec.plugin.Language
import community.flock.wirespec.plugin.gradle.CompileWirespecTask
import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    base
    alias(libs.plugins.dotenv)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.kotlin.jpa)
    alias(libs.plugins.kotlin.allopen)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
    alias(libs.plugins.wirespec)
}

group = "com.ritense"

tasks.bootJar {
    archiveBaseName.set("partnerportal")
    archiveVersion.set("") // removes version
    archiveClassifier.set("") // removes classifier
}

springBoot {
    buildInfo()
}

dependencyManagement {
    dependencies {
        // Transient dependency of spring boot gradle plugin. Override addresses https://nvd.nist.gov/vuln/detail/CVE-2025-48924
        dependency(
            libs.commons.lang3
                .get()
                .toString(),
        )
        // Transient dependency of spring-boot-starter-logging. Override addresses https://nvd.nist.gov/vuln/detail/CVE-2025-68161
        dependency(
            libs.log4j.api
                .get()
                .toString(),
        )
        // Managed by the Spring Boot BOM. Override addresses the CVE-2026-53434/55276/59083/59084 tomcat family.
        dependency(
            libs.tomcat.embed.core
                .get()
                .toString(),
        )
    }
}

kotlin {
    jvmToolchain(25)
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
}

val mockitoAgent = configurations.create("mockitoAgent")

dependencies {
    mockitoAgent(libs.mockito.core) { isTransitive = false }

    // Submodules
    implementation(project(":domain"))

    // Spring Boot Starters
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.validation)

    // Database
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.postgresql)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.database.postgresql)

    // Security — the PP is an OAuth2 *client* (confidential, authorization_code), not a resource
    // server: the browser never holds a token, so no JWT is ever presented to this app.
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.oauth2.client)

    // RestClient to Valtimo. Not pulled in by spring-boot-starter-webmvc in Spring Boot 4's
    // modularised layout; without this, `RestClient.Builder` has no autoconfigured bean.
    implementation(libs.spring.boot.restclient)

    // Actuator
    implementation(libs.spring.boot.starter.actuator)

    // The collaborative-editing transport. The relay is a BinaryWebSocketHandler on the same
    // Tomcat that serves /api, so the session cookie that authorizes a REST call authorizes the
    // handshake too — one deployable, one auth model.
    implementation(libs.spring.boot.starter.websocket)

    // Logging
    implementation(libs.kotlin.logging)

    // Kotlin
    implementation(libs.kotlin.reflect)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.kotlinx.coroutines.core)

    // Wirespec integration
    implementation(libs.wirespec.integration.spring)
    implementation(libs.wirespec.integration.jackson)

    // Testing
    testImplementation(libs.spring.boot.starter.test) {
        exclude(group = libs.androidJson.get().group, module = libs.androidJson.get().name)
    }
    testImplementation("jakarta.annotation:jakarta.annotation-api")
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation(libs.spring.security.test)
    testImplementation(libs.reactor.test)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.assertions.arrow)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.mockwebserver)
    testRuntimeOnly(libs.junit.platform.launcher)
}

sourceSets {
    main {
        kotlin {
            srcDir(layout.buildDirectory.dir("internal/generated/wirespec"))
            srcDir(layout.buildDirectory.dir("external/generated/wirespec"))
        }
    }
}

// Wirespec
buildscript {
    dependencies {
        classpath(libs.wirespec.integration.spring)
    }
}

val wirespec by tasks.registering(CompileWirespecTask::class) {
    description = "Compile Wirespec specifications to Kotlin"
    group = "Wirespec"
    input = layout.projectDirectory.dir("src/main/wirespec")
    output = layout.buildDirectory.dir("internal/generated/wirespec")
    packageName = "com.ritense.partnerportal.api.generated"
    emitterClass = community.flock.wirespec.integration.spring.kotlin.emit.SpringKotlinEmitter::class.java
    languages = listOf(Language.Kotlin, Language.OpenAPIV3)
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
    dependsOn(wirespec)
}
// End of Wirespec

tasks.withType<BootRun> {
    environment = env.allVariables()
}

tasks.named<Test>("test") {
    jvmArgs("-javaagent:${mockitoAgent.asPath}")
    useJUnitPlatform()
}

spotless {
    kotlin {
        target("**/*.kt")
        targetExclude("build/**/*.kt")
        ktlint()
        licenseHeaderFile("templates/licenseHeaderFile.kt.template")
    }
    kotlinGradle {
        target("**/*.kts")
        targetExclude("settings.gradle.kts", "build/**/*.kts")
        ktlint()
        licenseHeaderFile("templates/licenseHeaderFile.kts.template", "(plugins|import |dependencyResolution|pluginManagement|@file)")
    }
}
