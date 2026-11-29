package com.optona.servicestream.eclipse;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jdt.launching.IVMInstall;
import org.eclipse.jdt.launching.IVMInstall2;
import org.eclipse.jdt.launching.IVMInstallType;
import org.eclipse.jdt.launching.JavaRuntime;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

/**
 * Adds the capture agent to the default VM arguments of every installed JRE, so all Java Run and Debug launches get
 * it. The agent jars are copied to the workspace state folder first, so the path stays valid across plugin updates.
 * The VM argument never changes; the port and token of the running workbench are in agent.conf next to the jars,
 * rewritten at every start. Disabling removes exactly what was added.
 */
final class AgentInstaller {
    private static final String MARKER = "servicestream-agent.jar";
    private static final String[] JARS = {MARKER, "servicestream-boot.jar", "servicestream-core.jar", "byte-buddy.jar"};

    private AgentInstaller() {}

    static synchronized void apply(boolean enabled, int port, String token, int maxBodyBytes) {
        try {
            String argument = null;
            if (enabled) {
                Path folder = copyAgent();
                Path conf = folder.resolve("agent.conf");
                Files.write(conf, ("port=" + port + "|token=" + token + "|max=" + maxBodyBytes).getBytes(StandardCharsets.UTF_8));
                argument = quoteIfNeeded("-javaagent:" + folder.resolve(MARKER) + "=conf=" + conf);
            }
            boolean changed = false;
            for (IVMInstallType type : JavaRuntime.getVMInstallTypes()) {
                for (IVMInstall vm : type.getVMInstalls()) {
                    if (vm instanceof IVMInstall2 vm2) changed |= update(vm2, argument);
                }
            }
            if (changed) JavaRuntime.saveVMConfiguration();
        } catch (Exception e) {
            Activator.warn("could not update the JRE VM arguments", e);
        }
    }

    private static boolean update(IVMInstall2 vm, String argument) {
        String current = vm.getVMArgs() == null ? "" : vm.getVMArgs();
        List<String> args = new ArrayList<>();
        for (String a : splitArgs(current)) {
            if (!a.contains(MARKER)) args.add(a); // ours is rebuilt below
        }
        if (argument != null) args.add(argument);
        String next = String.join(" ", args).trim();
        if (next.equals(current.trim())) return false;
        vm.setVMArgs(next.isEmpty() ? null : next);
        return true;
    }

    private static Path copyAgent() throws Exception {
        Bundle bundle = FrameworkUtil.getBundle(AgentInstaller.class);
        Path folder = Platform.getStateLocation(bundle).toFile().toPath();
        Files.createDirectories(folder);
        for (String jar : JARS) {
            URL url = FileLocator.find(bundle, new org.eclipse.core.runtime.Path("agent/" + jar), null);
            if (url == null) throw new IllegalStateException("bundled " + jar + " not found");
            Path target = folder.resolve(jar);
            try (InputStream in = url.openStream()) {
                byte[] bytes = in.readAllBytes();
                if (!Files.exists(target) || !Arrays.equals(Files.readAllBytes(target), bytes)) {
                    Path tmp = Files.createTempFile(folder, "agent", ".tmp");
                    Files.write(tmp, bytes);
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return folder;
    }

    private static String quoteIfNeeded(String argument) {
        return argument.contains(" ") ? "\"" + argument + "\"" : argument;
    }

    /** Splits on whitespace outside double quotes, keeping the quotes. */
    static List<String> splitArgs(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (char c : s.toCharArray()) {
            if (c == '"') quoted = !quoted;
            if (Character.isWhitespace(c) && !quoted) {
                if (cur.length() > 0) out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }
}
