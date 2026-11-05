# Синхронизация через Google Диск: настройка

Приложение просит у Google один доступ: `drive.appdata` (скрытая папка самого приложения на твоём Диске). Остальные файлы Диска оно не видит. Проверка Google для этого доступа не нужна.

1. Открой https://console.cloud.google.com и создай проект (например, «Рекомп-дневник»).
2. Включи Google Drive API: «APIs & Services» → «Library» → Google Drive API → Enable.
3. «OAuth consent screen» (экран согласия): тип External, название приложения, твоя почта. В «Scopes» добавь `.../auth/drive.appdata`. В «Test users» добавь свой Gmail (пока приложение в режиме Testing).
4. «Credentials» → «Create credentials» → «OAuth client ID»:
   - **Android**: package name `com.bogjot.recomp`, SHA-1 `4E:B9:46:3F:84:18:22:07:61:56:92:C3:0E:16:78:9A:F2:F0:5F:53` (отпечаток ключа, которым подписываются сборки).
   - **Web application**: в «Authorized JavaScript origins» адрес сайта (без слэша на конце). Полученный ID вида `…apps.googleusercontent.com` вставь в профиле на сайте или впиши в `GOOGLE_WEB_CLIENT_ID` в `index.html`.
5. В приложении на телефоне: Профиль → Синхронизация → «Войти через Google». На сайте то же самое.
