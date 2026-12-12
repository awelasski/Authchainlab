package org.authchain.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Android-native control and evidence view for synthetic, private-network tests. */
public final class MainActivity extends Activity {
    private static final int NAVY = Color.rgb(11, 18, 32);
    private static final int PANEL = Color.rgb(26, 38, 57);
    private static final int FG = Color.rgb(233, 239, 247);
    private static final int MUTED = Color.rgb(163, 178, 197);
    private static final int BLUE = Color.rgb(59, 130, 246);
    private static final int GREEN = Color.rgb(52, 211, 153);
    private static final int WRITE_DOCUMENT = 901;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private HistoryStore history;
    private LinearLayout page;
    private String currentTab = "scenarios";
    private String pendingExport = "[]";
    private String url;
    private String jobsUrl;
    private JSONArray jobsSnapshot = new JSONArray();
    private boolean busy = false;
    private EditText labelA;
    private EditText labelB;
    private EditText labelC;
    private EditText demoTitle;
    private EditText demoNotes;
    private JSONObject pendingManual;


    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(NAVY);
        getWindow().setNavigationBarColor(NAVY);
        history = new HistoryStore(this);
        url = getPreferences(MODE_PRIVATE).getString("lab_url", "http://10.0.2.2:8765");
        jobsUrl = getPreferences(MODE_PRIVATE).getString("jobs_url", "http://10.0.2.2:8770");
        render();
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView item = new TextView(this);
        item.setText(value);
        item.setTextColor(color);
        item.setTextSize(sp);
        item.setLineSpacing(dp(2), 1f);
        if (bold) item.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return item;
    }

    private Button button(String title, int color, View.OnClickListener handler) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setBackgroundTintList(ColorStateList.valueOf(color));
        b.setOnClickListener(handler);
        b.setEnabled(!busy);
        return b;
    }

    private void gap(LinearLayout parent, int size) {
        View spacer = new View(this);
        parent.addView(spacer, new LinearLayout.LayoutParams(1, dp(size)));
    }

    private void paragraph(LinearLayout parent, String s) {
        TextView p = text(s, 14, MUTED, false);
        parent.addView(p);
        gap(parent, 8);
    }

    private void heading(LinearLayout parent, String s) {
        TextView h = text(s, 18, FG, true);
        parent.addView(h);
        gap(parent, 10);
    }

    private LinearLayout card(LinearLayout into) {
        LinearLayout content = column();
        content.setPadding(dp(16), dp(16), dp(16), dp(16));
        content.setBackground(background(PANEL, 16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        into.addView(content, params);
        return content;
    }

    private void render() {
        LinearLayout root = column();
        root.setBackgroundColor(NAVY);
        root.setPadding(dp(16), dp(18), dp(16), dp(10));
        root.addView(text("AUTHCHAIN  /  MOBILE LAB", 21, FG, true));
        gap(root, 3);
        root.addView(text("Изолированные сценарии · без реальных аккаунтов", 12, MUTED, false));
        gap(root, 15);
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        tab(nav, "Сценарии", "scenarios");
        tab(nav, "Задания", "jobs");
        tab(nav, "История", "history");
        tab(nav, "Стенд", "settings");
        root.addView(nav);
        gap(root, 16);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        page = column();
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        if (currentTab.equals("jobs")) renderJobs();
        else if (currentTab.equals("history")) renderHistory();
        else if (currentTab.equals("settings")) renderSettings();
        else renderScenarios();
    }

    private void tab(LinearLayout nav, String title, String key) {
        int color = currentTab.equals(key) ? BLUE : PANEL;
        Button b = button(title, color, v -> { currentTab = key; render(); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(47), 1);
        p.rightMargin = dp(5);
        nav.addView(b, p);
    }

    private void renderScenarios() {
        LinearLayout overview = card(page);
        heading(overview, "Сравнение трёх моделей");
        paragraph(overview, "Один и тот же фиктивный эпизод A → B → C может приводить к разным результатам в зависимости от привязки идентичности и уже открытой SSO-сессии.");
        overview.addView(text("История запусков: " + history.list().length(), 14, GREEN, true));
        gap(page, 5);
        renderManualInputs();
        scenarioCard("strict", "Строгая модель", "A подтверждён → сервис A → отображается A");
        scenarioCard("sticky-fixture", "Сохранённая транзакция", "Модель выдаёт C после изменения идентичности");
        scenarioCard("seamless-fixture", "Независимая SSO-сессия", "Подтверждён A, но интерфейс сохраняет C");
        if (busy) paragraph(page, "Выполняется запрос к тестовому API…");
    }

    private EditText manualField(LinearLayout parent, String label, String key, String initial) {
        parent.addView(text(label, 13, MUTED, true));
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setText(getPreferences(MODE_PRIVATE).getString(key, initial));
        field.setTextColor(FG);
        field.setHintTextColor(MUTED);
        field.setTextSize(15);
        parent.addView(field);
        gap(parent, 8);
        return field;
    }

    private void renderManualInputs() {
        LinearLayout form = card(page);
        heading(form, "Данные демонстрационного задания");
        paragraph(form, "Впишите произвольные тестовые идентификаторы TEST-..., название и заметку. Эти данные сохраняются только на устройстве и не отправляются на сервер.");
        demoTitle = manualField(form, "Название", "demo_title", "Проверка привязки сессии");
        labelA = manualField(form, "A · исходная тестовая учётная запись", "demo_a", "TEST-A");
        labelB = manualField(form, "B · тестовый контакт подтверждения", "demo_b", "TEST-B");
        labelC = manualField(form, "C · новая тестовая учётная запись", "demo_c", "TEST-C");
        demoNotes = manualField(form, "Заметки для отчёта", "demo_notes", "");
    }

    private JSONObject collectManual() throws Exception {
        String a = labelA.getText().toString().trim();
        String b = labelB.getText().toString().trim();
        String c = labelC.getText().toString().trim();
        String title = demoTitle.getText().toString().trim();
        String notes = demoNotes.getText().toString().trim();
        String pattern = "TEST-[A-Za-z0-9_-]{1,24}";
        if (!a.matches(pattern) || !b.matches(pattern) || !c.matches(pattern)) {
            throw new IllegalArgumentException("Используйте идентификаторы TEST-... (латинские буквы, цифры, _, -)");
        }
        if (a.equals(b) || a.equals(c) || b.equals(c)) {
            throw new IllegalArgumentException("A, B и C должны иметь разные тестовые идентификаторы");
        }
        if (title.isEmpty() || title.length() > 64 || notes.length() > 160) {
            throw new IllegalArgumentException("Название: от 1 до 64 символов; заметка: до 160");
        }
        getPreferences(MODE_PRIVATE).edit()
                .putString("demo_a", a).putString("demo_b", b).putString("demo_c", c)
                .putString("demo_title", title).putString("demo_notes", notes).apply();
        JSONObject identities = new JSONObject();
        identities.put("A", a).put("B", b).put("C", c);
        return new JSONObject().put("title", title).put("notes", notes).put("identifiers", identities);
    }

    private void attachManual(JSONObject result, JSONObject manual) throws Exception {
        if (manual == null) return;
        result.put("manual_demo", manual);
        JSONObject ids = manual.getJSONObject("identifiers");
        String subject = result.optString("authenticated_subject");
        String service = result.optString("service_subject");
        String displayed = result.optString("displayed_subject");
        result.put("authenticated_label", ids.optString(subject, subject));
        result.put("service_label", ids.optString(service, service));
        result.put("displayed_label", ids.optString(displayed, displayed));
    }

    private void scenarioCard(String name, String title, String subtitle) {
        LinearLayout c = card(page);
        heading(c, title);
        paragraph(c, subtitle);
        c.addView(button("Запустить автономно", BLUE, v -> runOffline(name)));
        c.addView(button("Запустить на локальном API", Color.rgb(20, 113, 105), v -> runRemote(name)));
        c.addView(button("В очередь заданий", Color.rgb(88, 63, 154), v -> enqueueDemo(name)));
    }

    private void enqueueDemo(String scenario) {
        if (busy) return;
        final JSONObject manual;
        try { manual = collectManual(); }
        catch (Exception e) { showError(e); return; }
        busy = true;
        render();
        final String base = jobsUrl;
        io.execute(() -> {
            try {
                JSONObject req = new JSONObject();
                req.put("scenario", scenario);
                req.put("title", manual.optString("title"));
                req.put("notes", manual.optString("notes"));
                req.put("identifiers", manual.getJSONObject("identifiers"));
                JSONObject created = ApiClient.createJob(base, req);
                runOnUiThread(() -> {
                    busy = false;
                    currentTab = "jobs";
                    render();
                    message("Задание создано: " + created.optString("status"));
                    refreshJobs();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false;
                    currentTab = "scenarios";
                    render();
                    showError(e);
                });
            }
        });
    }

    private void refreshJobs() {
        if (busy) return;
        busy = true;
        final String base = jobsUrl;
        io.execute(() -> {
            try {
                JSONObject response = ApiClient.listJobs(base);
                JSONArray rows = response.getJSONArray("jobs");
                runOnUiThread(() -> {
                    jobsSnapshot = rows;
                    busy = false;
                    if (currentTab.equals("jobs")) render();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false;
                    if (currentTab.equals("jobs")) render();
                    showError(e);
                });
            }
        });
    }

    private void renderJobs() {
        LinearLayout overview = card(page);
        heading(overview, "Очередь заданий");
        paragraph(overview, "Синтетический конвейер: queued → leased → running → completed / retry / failed / cancelled. Сервер хранит задания в SQLite.");
        overview.addView(text("Заданий в списке: " + jobsSnapshot.length(), 14, GREEN, true));
        overview.addView(button("Обновить статусы", BLUE, v -> refreshJobs()));
        if (busy) paragraph(page, "Загружаются данные очереди…");
        if (jobsSnapshot.length() == 0) {
            LinearLayout empty = card(page);
            heading(empty, "Нет загруженных заданий");
            paragraph(empty, "Откройте «Сценарии», заполните тестовые A/B/C и нажмите «В очередь заданий». Затем обновите список.");
        }
        for (int i = 0; i < jobsSnapshot.length(); i++) {
            JSONObject job = jobsSnapshot.optJSONObject(i);
            if (job == null) continue;
            JSONObject payload = job.optJSONObject("payload");
            String title = payload == null ? job.optString("id") : payload.optString("title");
            String status = job.optString("status");
            LinearLayout entry = card(page);
            heading(entry, title);
            paragraph(entry, "Статус: " + status + "  ·  Попыток: " + job.optInt("attempts"));
            if (payload != null) paragraph(entry, "Сценарий: " + payload.optString("scenario"));
            JSONObject result = job.optJSONObject("result");
            if (result != null) {
                entry.addView(text("Verified: " + result.optString("authenticated_label")
                        + "  UI: " + result.optString("displayed_label"), 13, GREEN, true));
                gap(entry, 8);
            }
            entry.addView(button("Открыть журнал", BLUE, v -> showJobDetail(job)));
            if (status.equals("queued") || status.equals("retry") ||
                    status.equals("leased") || status.equals("running")) {
                entry.addView(button("Отменить", Color.rgb(139, 49, 66),
                        v -> cancelJob(job.optString("id"))));
            }
        }
    }

    private void showJobDetail(JSONObject job) {
        StringBuilder out = new StringBuilder();
        JSONObject payload = job.optJSONObject("payload");
        if (payload != null) {
            out.append(payload.optString("scenario")).append("\n");
            JSONObject ids = payload.optJSONObject("identifiers");
            if (ids != null) {
                out.append("A: ").append(ids.optString("A")).append("\n")
                        .append("B: ").append(ids.optString("B")).append("\n")
                        .append("C: ").append(ids.optString("C")).append("\n");
            }
        }
        out.append("\nID: ").append(job.optString("id"))
                .append("\nStatus: ").append(job.optString("status"))
                .append("\nAttempts: ").append(job.optInt("attempts")).append("\n\n");
        JSONArray events = job.optJSONArray("events");
        if (events != null) {
            for (int i = 0; i < events.length(); i++) {
                JSONObject e = events.optJSONObject(i);
                if (e != null) out.append(e.optString("at")).append("\n")
                        .append(e.optString("status")).append(" · ")
                        .append(e.optString("detail")).append("\n\n");
            }
        }
        JSONObject result = job.optJSONObject("result");
        if (result != null) out.append("Подтверждён: ").append(result.optString("authenticated_label"))
                .append("\nПоказан: ").append(result.optString("displayed_label")).append("\n");
        new AlertDialog.Builder(this).setTitle("Журнал задания")
                .setMessage(out.toString()).setPositiveButton("Закрыть", null).show();
    }

    private void cancelJob(String id) {
        if (busy) return;
        new AlertDialog.Builder(this).setTitle("Отменить задание?")
                .setNegativeButton("Нет", null).setPositiveButton("Отменить", (d, choice) -> {
                    busy = true;
                    final String base = jobsUrl;
                    io.execute(() -> {
                        try {
                            ApiClient.cancelJob(base, id);
                            runOnUiThread(() -> { busy = false; refreshJobs(); });
                        } catch (Exception e) {
                            runOnUiThread(() -> { busy = false; showError(e); });
                        }
                    });
                }).show();
    }

    private void runOffline(String scenario) {
        try {
            pendingManual = collectManual();
            complete(FixtureEngine.simulate(scenario));
        } catch (Exception e) { showError(e); }
    }

    private void runRemote(String scenario) {
        if (busy) return;
        try { pendingManual = collectManual(); } catch (Exception e) { showError(e); return; }
        busy = true;
        render();
        final String base = url;
        io.execute(() -> {
            try {
                final JSONObject response = ApiClient.simulate(base, scenario);
                runOnUiThread(() -> { busy = false; complete(response); });
            } catch (Exception e) {
                runOnUiThread(() -> { busy = false; render(); showError(e); });
            }
        });
    }

    private void complete(JSONObject result) {
        try {
            if (!result.optBoolean("synthetic", false))
                throw new IllegalArgumentException("Ответ не отмечен как синтетический");
            attachManual(result, pendingManual);
            pendingManual = null;
            history.append(result);
            render();
            showResult(result);
        } catch (Exception e) { showError(e); }
    }

    private void showResult(JSONObject result) {
        StringBuilder sb = new StringBuilder();
        JSONObject manual = result.optJSONObject("manual_demo");
        if (manual != null) {
            sb.append("Задание: ").append(manual.optString("title")).append("\n");
            JSONObject ids = manual.optJSONObject("identifiers");
            if (ids != null) {
                sb.append("A: ").append(ids.optString("A"))
                  .append("  B: ").append(ids.optString("B"))
                  .append("  C: ").append(ids.optString("C")).append("\n");
            }
            if (!manual.optString("notes").isEmpty())
                sb.append("Примечание: ").append(manual.optString("notes")).append("\n");
            sb.append("\n");
        }
        sb.append("Сценарий: ").append(result.optString("scenario")).append("\n")
          .append("Источник: ").append(result.optString("source")).append("\n")
          .append("Подтверждённый субъект: ").append(result.optString("authenticated_subject")).append("\n")
          .append("Сессия сервиса: ").append(result.optString("service_subject")).append("\n")
          .append("Показанный аккаунт: ").append(result.optString("displayed_subject")).append("\n");
        if (manual != null)
            sb.append("Метки: auth=").append(result.optString("authenticated_label"))
              .append(", service=").append(result.optString("service_label"))
              .append(", UI=").append(result.optString("displayed_label")).append("\n");
        sb.append("\n");
        JSONArray events = result.optJSONArray("events");
        if (events != null) {
            for (int i = 0; i < events.length(); i++) {
                JSONObject item = events.optJSONObject(i);
                if (item != null) {
                    sb.append(i + 1).append(". ").append(item.optString("phase"))
                      .append(" · ").append(item.optInt("http_status_model"))
                      .append("\n").append(item.optString("detail")).append("\n\n");
                }
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Результат лабораторного запуска")
                .setMessage(sb.toString())
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void renderHistory() {
        LinearLayout toolbar = card(page);
        heading(toolbar, "Локальный журнал");
        paragraph(toolbar, "Хранятся только синтетические события. Записи остаются на устройстве до удаления или экспорта.");
        toolbar.addView(button("Экспортировать JSON", BLUE, v -> exportHistory()));
        toolbar.addView(button("Очистить историю", Color.rgb(139, 49, 66), v -> confirmClear()));
        JSONArray runs = history.list();
        if (runs.length() == 0) {
            LinearLayout empty = card(page);
            heading(empty, "История пока пуста");
            paragraph(empty, "Запустите один из трёх сценариев во вкладке «Сценарии».");
            return;
        }
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run == null) continue;
            LinearLayout entry = card(page);
            JSONObject input = run.optJSONObject("manual_demo");
            entry.addView(text(input == null ? run.optString("scenario") : input.optString("title"), 16, FG, true));
            if (input != null) {
                JSONObject ids = input.optJSONObject("identifiers");
                if (ids != null) paragraph(entry, "A: " + ids.optString("A") + " · B: " + ids.optString("B") + " · C: " + ids.optString("C"));
            }
            gap(entry, 6);
            paragraph(entry, run.optString("timestamp") + " · " + run.optString("source"));
            entry.addView(text("Auth: " + run.optString("authenticated_subject")
                    + "   Session: " + run.optString("service_subject")
                    + "   UI: " + run.optString("displayed_subject"), 12, GREEN, true));
            entry.addView(button("Просмотреть события", BLUE, v -> showResult(run)));
        }
    }

    private void confirmClear() {
        new AlertDialog.Builder(this).setTitle("Удалить локальные запуски?")
                .setMessage("Все сохранённые результаты на этом устройстве будут удалены.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (dialog, which) -> { history.clear(); render(); })
                .show();
    }

    private void exportHistory() {
        pendingExport = history.list().toString();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "authchain-lab-history.json");
        startActivityForResult(intent, WRITE_DOCUMENT);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != WRITE_DOCUMENT || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try (OutputStream stream = getContentResolver().openOutputStream(uri, "w")) {
            if (stream == null) throw new IllegalStateException("Невозможно открыть файл");
            stream.write(pendingExport.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "История экспортирована", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { showError(e); }
    }

    private void renderSettings() {
        LinearLayout settings = card(page);
        heading(settings, "Лабораторный сервер");
        paragraph(settings, "Адрес API на своём компьютере или в приватной LAN. Для Android-эмулятора используется 10.0.2.2; для телефона — локальный IP машины со стендом.");
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setText(url);
        field.setTextColor(FG);
        field.setHintTextColor(MUTED);
        field.setHint("http://10.0.2.2:8765");
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        settings.addView(field);
        settings.addView(button("Сохранить адрес", BLUE, v -> {
            String candidate = field.getText().toString().trim();
            if (!ApiClient.isPrivateLabUrl(candidate)) {
                message("Допускаются только адреса localhost и приватной сети");
                return;
            }
            url = candidate;
            getPreferences(MODE_PRIVATE).edit().putString("lab_url", url).apply();
            message("Адрес сохранён");
        }));
        settings.addView(button("Проверить API", Color.rgb(20, 113, 105), v -> checkHealth()));
        LinearLayout jobs = card(page);
        heading(jobs, "API очереди заданий");
        paragraph(jobs, "Отдельный синтетический обработчик заданий, по умолчанию порт 8770.");
        EditText queueAddress = new EditText(this);
        queueAddress.setSingleLine(true);
        queueAddress.setText(jobsUrl);
        queueAddress.setTextColor(FG);
        queueAddress.setTextSize(14);
        jobs.addView(queueAddress);
        jobs.addView(button("Сохранить API очереди", BLUE, v -> {
            String candidate = queueAddress.getText().toString().trim();
            if (!ApiClient.isPrivateLabUrl(candidate)) {
                message("Требуется приватный адрес стенда"); return;
            }
            jobsUrl = candidate;
            getPreferences(MODE_PRIVATE).edit().putString("jobs_url", candidate).apply();
            message("Адрес очереди сохранён");
        }));
        LinearLayout info = card(page);
        heading(info, "Сетевые ограничения");
        paragraph(info, "Приложение передаёт только названия синтетических сценариев. Оно не собирает номера телефонов, OTP, cookie, токены или данные аккаунтов. Подключение к общедоступным доменам заблокировано.");
        paragraph(info, "Python-стенд по умолчанию слушает только 127.0.0.1:8765; при запуске на реальном смартфоне серверу потребуется адрес доступной локальной сети.");
    }

    private void checkHealth() {
        if (busy) return;
        busy = true;
        final String base = url;
        io.execute(() -> {
            try {
                JSONObject health = ApiClient.health(base);
                runOnUiThread(() -> { busy = false; message("API доступен: " + health.optString("name")
                        + " · v" + health.optInt("schema_version")); });
            } catch (Exception e) {
                runOnUiThread(() -> { busy = false; showError(e); });
            }
        });
    }

    private void message(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private void showError(Exception e) {
        new AlertDialog.Builder(this).setTitle("Ошибка")
                .setMessage(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
                .setPositiveButton("Понятно", null).show();
    }
}
