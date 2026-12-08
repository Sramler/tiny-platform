import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class FesodMatchedBenchmark {
    private record Variant(String version, URLClassLoader loader, Method read) implements AutoCloseable {
        @Override public void close() throws java.io.IOException {
            loader.close();
        }
    }

    private static native void snapshot(long[] counters);

    private static Variant load(Path classes, Path classpath, String expected) throws Exception {
        var dependencies = Files.readString(classpath).strip().split(":");
        var urls = new URL[dependencies.length + 1];
        urls[0] = classes.toUri().toURL();
        for (int i = 0; i < dependencies.length; i++) {
            urls[i + 1] = Path.of(dependencies[i]).toUri().toURL();
        }
        var loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader());
        try {
            var poi = Class.forName("org.apache.poi.Version", true, loader);
            String version = (String) poi.getMethod("getVersion").invoke(null);
            if (!version.equals(expected)) {
                throw new IllegalStateException("Expected POI " + expected + ", loaded " + version);
            }
            for (String name : List.of("org.apache.poi.Version", "org.apache.xmlbeans.XmlObject",
                    "org.apache.fesod.sheet.FesodSheet")) {
                var type = Class.forName(name, false, loader);
                System.out.printf("D,%s,%s,%s%n", version, name,
                        type.getProtectionDomain().getCodeSource().getLocation());
            }
            var workload = Class.forName("FesodReadWorkload", true, loader);
            return new Variant(version, loader, workload.getMethod("read", String.class));
        } catch (Exception | LinkageError failure) {
            loader.close();
            throw failure;
        }
    }

    public static void main(String[] args) throws Exception {
        System.load(args[0]);
        var classes = Path.of(args[1]);
        String fixture = args[4];
        int fork = Integer.parseInt(args[5]);
        int warmup = Integer.parseInt(args[6]);
        int pairs = Integer.parseInt(args[7]);
        var bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isCurrentThreadCpuTimeSupported() || !bean.isThreadAllocatedMemorySupported()) {
            throw new IllegalStateException("JVM must support thread CPU and allocation counters");
        }
        bean.setThreadCpuTimeEnabled(true);
        bean.setThreadAllocatedMemoryEnabled(true);

        long[] before = new long[6];
        long[] after = new long[6];
        snapshot(before);
        var thread = Thread.currentThread();
        var originalLoader = thread.getContextClassLoader();
        try (var oldPoi = load(classes, Path.of(args[2]), "5.5.1");
                var newPoi = load(classes, Path.of(args[3]), "6.0.0")) {
            List<Variant> variants = List.of(oldPoi, newPoi);
            for (int cycle = -warmup; cycle < pairs; cycle++) {
                for (int order = 0; order < 2; order++) {
                    var variant = variants.get(Math.floorMod(cycle + order + fork, 2));
                    thread.setContextClassLoader(variant.loader());
                    snapshot(before);
                    long allocated = bean.getCurrentThreadAllocatedBytes();
                    long cpu = bean.getCurrentThreadCpuTime();
                    long wall = System.nanoTime();
                    variant.read().invoke(null, fixture);
                    long wallNs = System.nanoTime() - wall;
                    long cpuNs = bean.getCurrentThreadCpuTime() - cpu;
                    long allocatedBytes = bean.getCurrentThreadAllocatedBytes() - allocated;
                    snapshot(after);

                    var row = new StringBuilder(String.format("S,%d,%d,%d,%s,%d,%d,%d",
                            fork, cycle, order, variant.version(), wallNs, cpuNs, allocatedBytes));
                    for (int counter = 0; counter < before.length; counter++) {
                        row.append(',').append(after[counter] - before[counter]);
                    }
                    System.out.println(row);
                }
            }
        } finally {
            thread.setContextClassLoader(originalLoader);
        }
    }
}
