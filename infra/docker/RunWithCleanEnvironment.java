import java.util.Map;

/**
 * Build-time helper: runs a command with an almost empty environment (PATH, JAVA_HOME, LANG only)
 * and exits with its exit code. The AOT training run uses it so that variables a builder injects
 * into RUN steps (BuildKit's OpenTelemetry tracing sets OTEL_EXPORTER_OTLP_ENDPOINT=unix://...,
 * which Spring Boot maps onto its OTLP exporters) cannot change or break what is trained. The image
 * has no shell, so `env -i` is not available.
 */
public final class RunWithCleanEnvironment {
    private RunWithCleanEnvironment() {}

    public static void main(String[] command) throws Exception {
        ProcessBuilder process = new ProcessBuilder(command).inheritIO();
        Map<String, String> environment = process.environment();
        Map<String, String> keep = Map.of(
                "PATH", System.getenv().getOrDefault("PATH", "/usr/bin:/bin"),
                "JAVA_HOME", System.getenv().getOrDefault("JAVA_HOME", ""),
                "LANG", "C.UTF-8");
        environment.clear();
        environment.putAll(keep);
        System.exit(process.start().waitFor());
    }
}
