package org.authchain.mobile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/** Offline, fictional-only auth continuity model. No network or credentials. */
public final class FixtureEngine {
    private FixtureEngine() {}

    public static JSONObject simulate(String scenario) throws JSONException {
        if (!scenario.equals("strict") && !scenario.equals("sticky-fixture")
                && !scenario.equals("seamless-fixture")) {
            throw new IllegalArgumentException("Unknown laboratory scenario");
        }
        final JSONArray events = new JSONArray();
        add(events, "start", "Транзакция начата для фиктивного субъекта A", 200);
        add(events, "challenge", "Тестовый challenge для A; условный контакт B", 200);
        final String authSubject;
        final String serviceSubject;
        final String shownSubject;
        if (scenario.equals("strict")) {
            add(events, "identity-change", "Переход к C отклонён серверной моделью", 409);
            add(events, "proof", "Подтверждение относится только к A", 200);
            authSubject = "A";
            serviceSubject = "A";
            shownSubject = "A";
        } else if (scenario.equals("sticky-fixture")) {
            add(events, "identity-change", "Модель намеренно сохраняет старую транзакцию", 200);
            add(events, "proof", "Модель выдаёт идентичность C", 200);
            authSubject = "C";
            serviceSubject = "C";
            shownSubject = "C";
        } else {
            add(events, "proof", "Транзакция подтверждает A", 200);
            add(events, "sso", "У приложения уже есть самостоятельная сессия C", 200);
            authSubject = "A";
            serviceSubject = "A";
            shownSubject = "C";
        }
        final JSONObject result = new JSONObject();
        result.put("schema_version", 1);
        result.put("source", "offline-fixture");
        result.put("synthetic", true);
        result.put("run_id", UUID.randomUUID().toString());
        result.put("timestamp", isoTime());
        result.put("scenario", scenario);
        result.put("authenticated_subject", authSubject);
        result.put("service_subject", serviceSubject);
        result.put("displayed_subject", shownSubject);
        result.put("events", events);
        return result;
    }

    private static void add(JSONArray events, String phase, String detail, int status)
            throws JSONException {
        JSONObject event = new JSONObject();
        event.put("phase", phase);
        event.put("detail", detail);
        event.put("http_status_model", status);
        events.put(event);
    }

    private static String isoTime() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date());
    }
}
