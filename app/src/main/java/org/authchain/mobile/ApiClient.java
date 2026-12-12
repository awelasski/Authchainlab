package org.authchain.mobile;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Only talks to user-configured loopback or private-LAN laboratory services. */
public final class ApiClient {
    private ApiClient() {}

    public static boolean isPrivateLabUrl(String base) {
        try {
            URI uri = URI.create(base.trim());
            if (!"http".equalsIgnoreCase(uri.getScheme())
                    && !"https".equalsIgnoreCase(uri.getScheme())) return false;
            if (uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) return false;
            if (uri.getRawPath() != null && !uri.getRawPath().isEmpty()
                    && !uri.getRawPath().equals("/")) return false;
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(java.util.Locale.ROOT);
            if (host.equals("localhost") || host.equals("127.0.0.1")
                    || host.equals("10.0.2.2") || host.equals("[::1]")) return true;
            String[] parts = host.split("\\.");
            if (parts.length != 4) return false;
            int[] octet = new int[4];
            for (int i = 0; i < 4; i++) {
                if (!parts[i].matches("[0-9]{1,3}")) return false;
                octet[i] = Integer.parseInt(parts[i]);
                if (octet[i] > 255) return false;
            }
            return octet[0] == 10 || (octet[0] == 192 && octet[1] == 168)
                    || (octet[0] == 172 && octet[1] >= 16 && octet[1] <= 31);
        } catch (Exception e) { return false; }
    }

    public static JSONObject health(String base) throws Exception {
        return send(base, "/api/v1/health", null);
    }

    public static JSONObject simulate(String base, String scenario) throws Exception {
        JSONObject body = new JSONObject();
        body.put("scenario", scenario);
        return send(base, "/api/v1/simulate", body);
    }

    /** v2 synthetic task API. Never sends credentials or OTP values. */
    public static JSONObject createJob(String base, JSONObject job) throws Exception {
        return send(base, "/api/v2/jobs", job);
    }

    public static JSONObject listJobs(String base) throws Exception {
        return send(base, "/api/v2/jobs?limit=50", null);
    }

    public static JSONObject getJob(String base, String jobId) throws Exception {
        if (!jobId.matches("[0-9a-fA-F-]{36}")) throw new IOException("Некорректный ID задания");
        return send(base, "/api/v2/jobs/" + jobId, null);
    }

    public static JSONObject cancelJob(String base, String jobId) throws Exception {
        if (!jobId.matches("[0-9a-fA-F-]{36}")) throw new IOException("Некорректный ID задания");
        return send(base, "/api/v2/jobs/" + jobId + "/cancel", new JSONObject());
    }

    private static JSONObject send(String base, String path, JSONObject body) throws Exception {
        if (!isPrivateLabUrl(base)) throw new IOException("Требуется localhost или приватный LAN-адрес");
        String normalized = base.trim().replaceAll("/+$", "");
        HttpURLConnection connection = (HttpURLConnection) new URL(normalized + path).openConnection();
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(6000);
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        if (body != null) {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
        }
        try {
            int status = connection.getResponseCode();
            InputStream in = (status >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (in == null) throw new IOException("HTTP " + status + ": пустой ответ");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] tmp = new byte[4096];
            int n;
            try (InputStream stream = in) {
                while ((n = stream.read(tmp)) != -1) {
                    buffer.write(tmp, 0, n);
                    if (buffer.size() > 262144) throw new IOException("Ответ слишком большой");
                }
            }
            JSONObject response = new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            if (status < 200 || status >= 300) throw new IOException("HTTP " + status + ": " + response.optString("error", "unexpected_status"));
            return response;
        } finally { connection.disconnect(); }
    }
}
