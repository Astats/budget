import java.net.HttpURLConnection;
import java.net.URI;

/**
 * Container healthcheck for an image without a shell or curl: exits 0 when the readiness probe on
 * the private management port answers 200. Port and path can be overridden for other roles.
 */
public final class HealthCheck {
    private HealthCheck() {}

    public static void main(String[] args) throws Exception {
        String url = args.length > 0 ? args[0] : "http://127.0.0.1:8081/actuator/health/readiness";
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(3_000);
        int status;
        try {
            status = connection.getResponseCode();
        } catch (java.io.IOException e) {
            status = -1;
        }
        System.exit(status == 200 ? 0 : 1);
    }
}
