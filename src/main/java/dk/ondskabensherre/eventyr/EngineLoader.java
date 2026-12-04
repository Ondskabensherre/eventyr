package dk.ondskabensherre.eventyr;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Loads the gameplay code (every class except the small host below) from a private copy of the plugin jar, child
 * first, so {@code /eventyr reload code} can throw the whole engine away and load a freshly uploaded Eventyr.jar
 * without a restart.
 *
 * <p>Host classes stay in the server's plugin class loader for the life of the server: {@link Eventyr},
 * {@link Module}, {@link CommandHub}, {@link EventyrBootstrap}, this loader and the {@code content} data model. An
 * update that changes any of them needs one restart; {@link #hostHash(Path)} lets the reload notice that.
 */
final class EngineLoader extends URLClassLoader {
    private static final String ROOT = "dk.ondskabensherre.eventyr.";

    EngineLoader(Path jarCopy, ClassLoader host) throws IOException {
        super("eventyr-engine", new URL[]{jarCopy.toUri().toURL()}, host);
    }

    static boolean isHost(String className) {
        if (!className.startsWith(ROOT)) return true;
        String rest = className.substring(ROOT.length());
        if (rest.startsWith("content.")) return true;
        String top = rest.contains("$") ? rest.substring(0, rest.indexOf('$')) : rest;
        return top.equals("Eventyr") || top.equals("Module") || top.equals("CommandHub")
                || top.equals("EventyrBootstrap") || top.equals("EngineLoader") || top.equals("Perf");
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (isHost(name)) return super.loadClass(name, resolve);
        synchronized (getClassLoadingLock(name)) {
            Class<?> c = findLoadedClass(name);
            if (c == null) {
                try {
                    c = findClass(name);
                } catch (ClassNotFoundException e) {
                    c = super.loadClass(name, false);
                }
            }
            if (resolve) resolveClass(c);
            return c;
        }
    }

    /** Resources come from the engine jar first (content defaults, rigs, audio lengths of the newest upload). */
    @Override
    public URL getResource(String name) {
        URL u = findResource(name);
        return u != null ? u : super.getResource(name);
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        URL u = getResource(name);
        try {
            if (u == null) return null;
            var con = u.openConnection();
            con.setUseCaches(false); // never hand out a cached JarFile of an older copy
            return con.getInputStream();
        } catch (IOException e) {
            return null;
        }
    }

    /** SHA-256 over the host classes in a jar: equal hashes mean the jar can be hot-loaded over the running host. */
    static String hostHash(Path jar) throws IOException {
        TreeMap<String, byte[]> host = new TreeMap<>();
        try (JarFile f = new JarFile(jar.toFile())) {
            for (Enumeration<JarEntry> en = f.entries(); en.hasMoreElements(); ) {
                JarEntry e = en.nextElement();
                String n = e.getName();
                if (!n.endsWith(".class")) continue;
                String cls = n.substring(0, n.length() - 6).replace('/', '.');
                if (!cls.startsWith(ROOT) || !isHost(cls)) continue;
                try (InputStream in = f.getInputStream(e)) {
                    host.put(n, in.readAllBytes());
                }
            }
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (var e : host.entrySet()) {
                md.update(e.getKey().getBytes());
                md.update(e.getValue());
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** Copies the jar to {@code dir/engine-<n>.jar} so the original can be replaced (and is never locked). */
    static Path copy(Path jar, Path dir, int n) throws IOException {
        Files.createDirectories(dir);
        Path out = dir.resolve("engine-" + n + ".jar");
        Files.copy(jar, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return out;
    }
}
