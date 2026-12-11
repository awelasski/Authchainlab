# AuthChain Mobile Lab

Android-приложение и Python HTTP API для **изолированного исследования синтетических** сценариев A → B → C. Проект не выполняет авторизацию реальных пользователей и не обращается к инфраструктуре операторов.

## Возможности

- **Сценарии:** `strict`, `sticky-fixture`, `seamless-fixture` с раздельным учётом `authenticated_subject`, `service_subject`, `displayed_subject`.
- **Офлайн:** три сценария работают без сервера.
- **Локальный API:** клиент подключается только к loopback или приватным адресам локальной сети.
- **История:** журнал синтетических запусков на Android, просмотр событий, экспорт JSON.

## Получить APK

Откройте вкладку **Actions → Build Android debug APK**. После успешного запуска откройте его страницу и скачайте артефакт **AuthChain-Mobile-Lab-debug-apk** — внутри файл `app-debug.apk`. Это отладочная сборка, не релиз для Play Store.

Чтобы запустить сборку вручную в Android Studio/Gradle, нужны **JDK 17, Android SDK 35 и Gradle 8.9**:

```sh
gradle --no-daemon :app:assembleDebug
```

Результат: `app/build/outputs/apk/debug/app-debug.apk`.

## Запуск локального тестового API

```sh
python3 -m unittest discover -s server/tests -v
python3 server/lab_api.py --host 127.0.0.1 --port 8765
```

В Android-эмуляторе используйте адрес `http://10.0.2.2:8765`. Для физического телефона допускается только выделенная приватная LAN и доступ к серверу по локальному IP; не открывайте неаутентифицированный тестовый API в интернет.

API: `GET /api/v1/health`, `GET /api/v1/scenarios`, `POST /api/v1/simulate` и `GET /api/v1/history`.

## Состав проекта

- `app/` — нативный клиент Android на Java.
- `server/` — Python HTTP-сервис и автоматические тесты.
- `.github/workflows/build-apk.yml` — проверка Python API и сборка APK.

**Примечание:** это самостоятельная лабораторная реализация; действующие API авторизации МТС, OTP, cookie, токены и реальные номера в ней отсутствуют.
