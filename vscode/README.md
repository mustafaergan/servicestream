# MyDebug Service Stream

See the web service traffic of the Java application you run from VS Code and send any captured request again with
one click.

- **Incoming** – requests your application receives (servlets, Spring MVC, JAX-RS, SOAP endpoints).
- **Outgoing** – calls your application makes to other services (REST and SOAP).
- **Send again** – press ▶ (or double-click a row) to repeat a request as captured, or edit the method, URL, headers
  and body first. The response is shown next to it. JSON and XML bodies are formatted.
- **Export / import** – select one or more rows (Ctrl or Shift click) and export them to a JSON file; a teammate
  imports the file and gets the same rows, ready to send. The file holds headers and bodies as captured, tokens and
  passwords included. Files are interchangeable with the IntelliJ IDEA plugin.
- **Stop / start listening** – the red button pauses the lists without restarting the application.

No code changes and no proxy: a small Java agent is attached automatically when the application is started with
**Run** or **Debug** (Debugger for Java). HTTPS calls are captured before encryption. Nothing leaves the machine; the
agent talks to the editor over a loopback socket.

## Use

1. Open the **Service Stream** view in the bottom panel (or run the command *Service Stream: Show*).
2. Start your application with *Run Java* or *Debug Java*.
3. Call one of its services; the request appears under *Incoming*, the calls it makes under *Outgoing*.

## What is captured

| Direction | Technology |
|---|---|
| Incoming | `javax.servlet` / `jakarta.servlet` (Tomcat, Jetty, Undertow, WebLogic; Spring MVC, JAX-RS, JAX-WS) |
| Outgoing | `HttpURLConnection`, `java.net.http.HttpClient`, Apache HttpClient 4/5, OkHttp 3/4/5 |

Not captured yet: reactive stacks (WebFlux, `WebClient`, Reactor Netty), Jetty client, gRPC, WebSocket frames.

## Settings

- `serviceStream.capture` – attach the agent to Java launches (default on).
- `serviceStream.confirmOutgoing` – ask before sending an outgoing non-GET call again (default on).
- `serviceStream.maxBodyKb` – kilobytes of each body the agent keeps (default 512).

Source and the IntelliJ IDEA plugin: <https://github.com/mustafaergan/servicestream>. Apache-2.0; bundles
[Byte Buddy](https://bytebuddy.net) (Apache-2.0).
