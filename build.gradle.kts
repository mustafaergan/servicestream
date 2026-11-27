import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "com.optona.servicestream"
version = providers.gradleProperty("pluginVersion").get()

java {
    // The IntelliJ 2026.2 platform is compiled to Java 25 bytecode.
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

// Jars that travel with the agent and are loaded in its own isolated class loader.
val agentLibs: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    intellijPlatform {
        val localPath = providers.gradleProperty("platformLocalPath").orNull
        if (!localPath.isNullOrBlank() && file(localPath).exists()) {
            local(localPath)
        } else {
            intellijIdea(providers.gradleProperty("platformVersion"))
        }
        bundledPlugin("com.intellij.java")
        pluginVerifier()
    }
    agentLibs("net.bytebuddy:byte-buddy:${providers.gradleProperty("byteBuddyVersion").get()}")
}

intellijPlatform {
    buildSearchableOptions = false
    instrumentCode = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = providers.gradleProperty("sinceBuild")
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("verifyOldestVersion"))
            providers.gradleProperty("platformLocalPath").orNull
                ?.takeIf { file(it).exists() }
                ?.let { local(file(it)) }
        }
    }
    publishing {
        token = providers.environmentVariable("JETBRAINS_MARKETPLACE_TOKEN")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // 2024.3+ IDEs run on Java 21.
    options.release = 21
}

// runIde can open a project on start: .\gradlew.bat runIde -PrunIdeProject=sample
tasks.named<JavaExec>("runIde") {
    providers.gradleProperty("runIdeProject").orNull?.let { args(file(it).absolutePath) }
}

// The runtime agent lives in <plugin>/agent: launcher (-javaagent), bootstrap hooks, core and Byte Buddy.
tasks.withType<org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask>().configureEach {
    into(rootProject.name + "/agent") {
        from(project(":agent").tasks.named("jar"))
        from(project(":boot").tasks.named("jar"))
        from(project(":core").tasks.named("jar"))
        from(agentLibs) { rename { "byte-buddy.jar" } }
    }
}

// Same layout outside the IDE, for trying the agent by hand: build/agent/*.jar
tasks.register<Sync>("agentDist") {
    into(layout.buildDirectory.dir("agent"))
    from(project(":agent").tasks.named("jar"))
    from(project(":boot").tasks.named("jar"))
    from(project(":core").tasks.named("jar"))
    from(agentLibs) { rename { "byte-buddy.jar" } }
}
