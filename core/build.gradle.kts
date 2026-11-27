plugins {
    java
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // Runs inside the target application JVM; Java 8 applications are supported too.
    options.release = 8
    options.compilerArgs.add("-Xlint:-options")
}

repositories {
    mavenCentral()
}

dependencies {
    compileOnly(project(":boot"))
    compileOnly("net.bytebuddy:byte-buddy:${providers.gradleProperty("byteBuddyVersion").get()}")
}

tasks.jar {
    archiveFileName = "servicestream-core.jar"
}
