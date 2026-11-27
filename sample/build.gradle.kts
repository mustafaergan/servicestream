plugins { java; application }
java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }
repositories { mavenCentral() }
dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.1.3"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.apache.httpcomponents.client5:httpclient5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.sun.xml.ws:jaxws-rt:4.0.3") // JAX-WS client for the SOAP example
}
application { mainClass = "com.demo.App" }
tasks.withType<JavaCompile> { options.compilerArgs.add("-parameters") }
// Prints the runtime class path, for starting the app by hand with -javaagent.
tasks.register("printClasspath") {
    val cp = sourceSets.main.get().runtimeClasspath
    doLast { println(cp.asPath) }
}
