# MyDebug Service Stream

An IntelliJ IDEA plugin that shows the web service traffic of the Java application you run from the IDE and lets
you send any captured request again with one click.

- **Incoming** – requests your application receives (servlets, Spring MVC, JAX-RS, SOAP endpoints).
- **Outgoing** – calls your application makes to other services.
- **Send again** – press ▶ (or double-click a row) to repeat a request as captured, or edit the method, URL, headers
  and body first. The response is shown next to it. JSON and XML bodies are formatted.
- **Export / import** – select one or more rows (Ctrl or Shift click) and export them to a JSON file; a teammate
  imports the file and gets the same rows, ready to send. The file holds headers and bodies as captured, tokens and
  passwords included.
- **Stop / start listening** – the first toolbar button pauses the lists without restarting the application.

Install it for your IDE:

- **IntelliJ IDEA** (2025.1+): [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/36543-mydebug-service-stream)
  (*Settings | Plugins*, search for "MyDebug Service Stream").
- **VS Code**: [Visual Studio Marketplace](https://marketplace.visualstudio.com/items?itemName=optona.mydebug-service-stream) (needs *Debugger for Java*).
- **Eclipse** (2024-09+, Java 21): [Eclipse Marketplace](https://marketplace.eclipse.org/content/mydebug-service-stream), or *Help | Install New Software* with the
  update site `https://mustafaergan.github.io/servicestream/eclipse/`.

## Demo

[![Demo video](docs/poster-en.jpg)](https://mustafaergan.github.io/servicestream/)

Watch the 78-second demo: [English](https://mustafaergan.github.io/servicestream/) ·
[Türkçe](https://mustafaergan.github.io/servicestream/tr.html). Türkçe açıklama: [README.tr.md](README.tr.md).

| | |
|---|---|
| ![Incoming requests](docs/screenshots/1-incoming.png) | ![Outgoing SOAP call](docs/screenshots/2-outgoing-soap.png) |
| ![Edited request sent again](docs/screenshots/3-send-again.png) | ![Rows selected for export](docs/screenshots/4-export.png) |

## How it works

No code changes and no proxy: a small Java agent is attached automatically when the application is started with
**Run** or **Debug**. HTTPS calls are captured before encryption. Nothing leaves the machine; the agent talks to the
IDE over a loopback socket.

It is independent of [MyDebug HotReload](https://github.com/mustafaergan/mydebug); the two can be installed together.

## What is captured

| Direction | Technology | Covers |
|---|---|---|
| Incoming | `javax.servlet` / `jakarta.servlet` | Tomcat, Jetty, Undertow, WebLogic; Spring MVC, JAX-RS, JAX-WS on top of them |
| Outgoing | `java.net.HttpURLConnection` | plain JDK code, JAX-WS / SOAP clients, Feign (default client), Spring `SimpleClientHttpRequestFactory` |
| Outgoing | `java.net.http.HttpClient` | Spring `RestClient` / `RestTemplate` defaults on recent Spring Boot |
| Outgoing | Apache HttpClient 4 and 5 | `RestTemplate` / `RestClient` / Feign with Apache |
| Outgoing | OkHttp 3, 4, 5 | Retrofit, Feign with OkHttp |

Not captured yet: reactive stacks (WebFlux, `WebClient`, Reactor Netty), Jetty client, gRPC, WebSocket frames, and
response bodies written through `response.getWriter()` (JSP and similar; Spring controllers use the output stream and
are captured). Bodies are kept up to 512 KB per message.

## Layout

| Folder | What |
|---|---|
| `src/` | The plugin: listener, tool window, request sender |
| `agent/` | `-javaagent` entry point; loads the core in an isolated class loader |
| `boot/` | The one class instrumented code calls; appended to the bootstrap class path |
| `core/` | Capture logic and the Byte Buddy instrumentation; Java 8 bytecode, reflection only |
| `vscode/` | The same tool as a VS Code extension (JavaScript, no build step); uses the same agent |
| `eclipse/` | The same tool as an Eclipse plugin (SWT view, Tycho build); uses the same agent |
| `sample/` | Spring Boot application with incoming services and outgoing calls through every supported client |

## Build

```
.\gradlew.bat buildPlugin
```

The plugin zip is written to `build/distributions`. Try it in a sandbox IDE with the sample project:

```
.\gradlew.bat runIde -PrunIdeProject=sample
```

Run `com.demo.App` there, open the *Service Stream* tool window and call `http://localhost:8085/call/jdk`.
`/call/soap` makes a JAX-WS call to a public SOAP test service on the internet; every other endpoint stays on localhost.

The VS Code extension is packaged with `npm run package` in `vscode/` (after `gradlew agentDist`); `npm test` there runs
it end to end against the sample application without the VS Code UI.

The Eclipse plugin is built with `mvn clean verify` in `eclipse/` (Tycho; after `gradlew agentDist`); the update site is
written to `eclipse/com.optona.servicestream.eclipse.site/target/repository`.

The agent can also be used without the IDE; `log=1` prints each exchange:

```
.\gradlew.bat agentDist
java -javaagent:build/agent/servicestream-agent.jar=log=1 -jar your-app.jar
```

## License

Apache-2.0. Bundles [Byte Buddy](https://bytebuddy.net) (Apache-2.0).
