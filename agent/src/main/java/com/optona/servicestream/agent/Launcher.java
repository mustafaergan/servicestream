package com.optona.servicestream.agent;

import java.io.File;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.jar.JarFile;

/**
 * {@code -javaagent} entry point. It stays tiny on purpose: the real agent and Byte Buddy are loaded in an isolated
 * class loader, so they never clash with the libraries of the application (which often ships its own Byte Buddy).
 * <p>Expected layout, all in the folder of this jar: {@code servicestream-boot.jar}, {@code servicestream-core.jar},
 * {@code byte-buddy.jar}.
 */
public final class Launcher {
    private Launcher() {}

    public static void premain(String args, Instrumentation inst) {
        try {
            File self = new File(Launcher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            File dir = self.getParentFile();
            File boot = new File(dir, "servicestream-boot.jar");
            File core = new File(dir, "servicestream-core.jar");
            File byteBuddy = new File(dir, "byte-buddy.jar");
            if (!boot.isFile() || !core.isFile() || !byteBuddy.isFile()) {
                System.err.println("[ServiceStream] agent disabled: missing jars in " + dir);
                return;
            }
            inst.appendToBootstrapClassLoaderSearch(new JarFile(boot));
            // Parent: the platform (Java 9+) / extension (Java 8) loader, never the application class path.
            ClassLoader parent = ClassLoader.getSystemClassLoader().getParent();
            URLClassLoader loader = new URLClassLoader(new URL[] {core.toURI().toURL(), byteBuddy.toURI().toURL()}, parent);
            Class<?> coreClass = Class.forName("com.optona.servicestream.core.Core", true, loader);
            coreClass.getMethod("start", String.class, Instrumentation.class).invoke(null, args, inst);
        } catch (Throwable t) {
            // The agent must never stop the application from starting.
            System.err.println("[ServiceStream] agent disabled: " + t);
        }
    }
}
