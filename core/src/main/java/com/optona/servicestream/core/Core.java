package com.optona.servicestream.core;

import static net.bytebuddy.matcher.ElementMatchers.hasSuperClass;
import static net.bytebuddy.matcher.ElementMatchers.isAbstract;
import static net.bytebuddy.matcher.ElementMatchers.isPublic;
import static net.bytebuddy.matcher.ElementMatchers.nameContains;
import static net.bytebuddy.matcher.ElementMatchers.nameEndsWith;
import static net.bytebuddy.matcher.ElementMatchers.nameStartsWith;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.not;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

import com.optona.servicestream.boot.Hooks;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.utility.JavaModule;

/**
 * Agent core, loaded by the launcher in an isolated class loader.
 * <p>Arguments, separated by {@code +} or {@code |}:{@code port} and {@code token} of the IDE listener, {@code project} and
 * {@code name} to label the run, {@code max} body bytes kept per message, {@code log=1} to echo each exchange on
 * stderr, {@code debug=1} for instrumentation details.
 */
public final class Core {
    private Core() {}

    private static final String ADVICE = Advices.class.getName() + "$";

    public static void start(String args, Instrumentation inst) {
        // Launchers that type the command into a shell (VS Code, Eclipse) cannot pass '|' safely: they give the
        // options in an environment variable and attach the agent without arguments.
        if (args == null || args.trim().isEmpty()) args = System.getenv("SERVICESTREAM_AGENT");
        Map<String, String> options = parse(args);
        // Eclipse keeps the agent in the JRE's default VM arguments, which outlive an IDE session: the port and token
        // of the current session are read from a file the plugin rewrites at every start.
        String conf = options.get("conf");
        if (conf != null) options.putAll(parse(readConf(conf)));
        Log.debug = "1".equals(options.get("debug"));
        int port = number(options.get("port"), 0);
        int bodyLimit = number(options.get("max"), 512 * 1024);
        Sender sender = new Sender(port, options.get("token"), options.get("project"), options.get("name"),
                "1".equals(options.get("log")));

        openJdkInternals(inst);
        Hooks.handler = new Traffic(sender, bodyLimit);
        install(inst);
        sender.start();
        Log.info("agent ready" + (port > 0 ? " (reporting to the IDE on port " + port + ")" : " (no IDE port given)"));
    }

    private static void install(Instrumentation inst) {
        ClassLoader self = Core.class.getClassLoader();
        new AgentBuilder.Default()
                .disableClassFormatChanges()
                .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
                // Replaces the default, which would skip JDK classes.
                .ignore(nameStartsWith("net.bytebuddy.").or(nameStartsWith("com.optona.servicestream.")))
                .with(new AgentBuilder.Listener.Adapter() {
                    @Override
                    public void onError(String type, ClassLoader loader, JavaModule module, boolean loaded, Throwable t) {
                        Log.info("cannot instrument " + type + ": " + t);
                    }

                    @Override
                    public void onTransformation(net.bytebuddy.description.type.TypeDescription type, ClassLoader loader,
                                                 JavaModule module, boolean loaded,
                                                 net.bytebuddy.dynamic.DynamicType dynamicType) {
                        Log.debug("instrumented " + type.getName(), null);
                    }
                })

                // Incoming: the outermost of these calls on a thread is the request.
                .type(namedOneOf(
                        "javax.servlet.http.HttpServlet",
                        "jakarta.servlet.http.HttpServlet",
                        "org.apache.catalina.core.ApplicationFilterChain",
                        "weblogic.servlet.internal.FilterChainImpl",
                        "io.undertow.servlet.handlers.FilterHandler$FilterChainImpl",
                        "org.eclipse.jetty.servlet.ServletHandler$Chain",
                        "org.eclipse.jetty.servlet.ServletHandler$CachedChain",
                        "org.eclipse.jetty.ee10.servlet.ServletHandler$Chain",
                        "org.eclipse.jetty.ee10.servlet.FilterHolder$Wrapper"))
                .transform(new AgentBuilder.Transformer.ForAdvice().include(self)
                        .advice(namedOneOf("service", "doFilter").and(takesArguments(2)).and(isPublic())
                                .and(not(isAbstract())), ADVICE + "Servlet"))

                // Incoming bodies: the container's servlet streams. The name test keeps the hierarchy check cheap.
                .type(nameContains("InputStream").or(nameEndsWith("HttpInput"))
                        .and(hasSuperClass(namedOneOf("javax.servlet.ServletInputStream", "jakarta.servlet.ServletInputStream"))))
                .transform(new AgentBuilder.Transformer.ForAdvice().include(self)
                        .advice(named("read").and(takesArguments(byte[].class, int.class, int.class)).and(not(isAbstract())),
                                ADVICE + "ReadRange")
                        .advice(named("read").and(takesArguments(byte[].class)).and(not(isAbstract())), ADVICE + "ReadArray")
                        .advice(named("read").and(takesArguments(0)).and(not(isAbstract())), ADVICE + "ReadByte"))
                .type(nameContains("OutputStream").or(nameEndsWith("HttpOutput"))
                        .and(hasSuperClass(namedOneOf("javax.servlet.ServletOutputStream", "jakarta.servlet.ServletOutputStream"))))
                .transform(new AgentBuilder.Transformer.ForAdvice().include(self)
                        .advice(named("write").and(takesArguments(byte[].class, int.class, int.class)).and(not(isAbstract())),
                                ADVICE + "WriteRange")
                        .advice(named("write").and(takesArguments(byte[].class)).and(not(isAbstract())), ADVICE + "WriteArray")
                        .advice(named("write").and(takesArguments(int.class)).and(not(isAbstract())), ADVICE + "WriteByte"))

                // Outgoing: java.net.HttpURLConnection (http and https).
                .type(named("sun.net.www.protocol.http.HttpURLConnection"))
                .transform(new AgentBuilder.Transformer.ForAdvice().include(self)
                        .advice(named("connect").and(takesArguments(0)), ADVICE + "UrlConnect")
                        .advice(named("getOutputStream").and(takesArguments(0)), ADVICE + "UrlOutput")
                        .advice(named("getInputStream").and(takesArguments(0)), ADVICE + "UrlInput")
                        .advice(named("getErrorStream").and(takesArguments(0)), ADVICE + "UrlError")
                        .advice(named("disconnect").and(takesArguments(0)), ADVICE + "UrlDisconnect"))

                // Outgoing: java.net.http.HttpClient; send() goes through the same method.
                .type(named("jdk.internal.net.http.HttpClientImpl"))
                .transform(new AgentBuilder.Transformer.ForAdvice().include(self)
                        .advice(named("sendAsync").and(takesArguments(4)), ADVICE + "JdkClient"))

                // Outgoing: Apache HttpClient 5 and 4.
                .type(namedOneOf(
                        "org.apache.hc.client5.http.impl.classic.InternalHttpClient",
                        "org.apache.hc.client5.http.impl.classic.MinimalHttpClient",
                        "org.apache.http.impl.client.InternalHttpClient",
                        "org.apache.http.impl.client.MinimalHttpClient",
                        "org.apache.http.impl.client.AbstractHttpClient"))
                .transform(new AgentBuilder.Transformer.ForAdvice().include(self)
                        .advice(named("doExecute").and(takesArguments(3)).and(not(isAbstract())), ADVICE + "Apache"))

                // Outgoing: OkHttp 4/5 and 3.
                .type(namedOneOf("okhttp3.internal.connection.RealCall", "okhttp3.RealCall"))
                .transform(new AgentBuilder.Transformer.ForAdvice().include(self)
                        .advice(nameStartsWith("getResponseWithInterceptorChain").and(takesArguments(0)), ADVICE + "OkHttp"))

                .installOn(inst);
    }

    /**
     * Lets the agent read the wire-level request headers and the cached response code of HttpURLConnection, which
     * are not part of its API. On Java 8 there are no modules and nothing to do.
     */
    private static void openJdkInternals(Instrumentation inst) {
        try {
            Method getModule = Class.class.getMethod("getModule");
            Object javaBase = getModule.invoke(Object.class);
            Object mine = getModule.invoke(Core.class);
            Class<?> moduleType = Class.forName("java.lang.Module");
            Map<String, Set<Object>> opens = new HashMap<String, Set<Object>>();
            for (String pkg : new String[] {"java.net", "sun.net.www", "sun.net.www.protocol.http"}) {
                opens.put(pkg, Collections.singleton(mine));
            }
            Method redefine = Instrumentation.class.getMethod("redefineModule", moduleType, Set.class, Map.class,
                    Map.class, Set.class, Map.class);
            redefine.invoke(inst, javaBase, Collections.emptySet(), Collections.emptyMap(), opens,
                    Collections.emptySet(), Collections.emptyMap());
        } catch (NoSuchMethodException e) {
            // Java 8
        } catch (Throwable t) {
            Log.debug("cannot open JDK internals", t);
        }
    }

    private static String readConf(String file) {
        try {
            java.io.InputStream in = new java.io.FileInputStream(file);
            try {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                return new String(out.toByteArray(), "UTF-8").trim();
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null; // the IDE is not running: capture nothing
        }
    }

    private static Map<String, String> parse(String args) {
        Map<String, String> options = new HashMap<String, String>();
        if (args == null) return options;
        // "+" from IntelliJ (safe in the start scripts of application servers); "|" from the environment variable and
        // the conf file, and from older plugin versions.
        for (String part : args.split("[|+]")) {
            int eq = part.indexOf('=');
            if (eq > 0) options.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
        }
        return options;
    }

    private static int number(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
