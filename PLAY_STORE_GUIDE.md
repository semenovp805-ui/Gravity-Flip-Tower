# Как выложить игру в Google Play

## 0. Что нужно
- Аккаунт разработчика Google Play (разовый платёж $25): https://play.google.com/console
- Бесплатный аккаунт GitHub (для сборки)
- Адрес страницы с политикой конфиденциальности (см. шаг 5)

## 1. Свой ключ подписи (ОДИН раз, не теряй!)
На компьютере с Java выполни:
    keytool -genkeypair -v -keystore gravity.jks -alias gravity -keyalg RSA -keysize 2048 -validity 10000
Запомни пароли. Файл gravity.jks сохрани в 2–3 надёжных местах. Потеряешь ключ — обновлять игру будет сложно.
Превратить его в текст для GitHub: 
    Windows (PowerShell): [Convert]::ToBase64String([IO.File]::ReadAllBytes("gravity.jks")) | Set-Clipboard
    Mac/Linux:            base64 -w0 gravity.jks
(Подсказка: при создании приложения Google Play предложит «Play App Signing» — соглашайся, твой ключ станет ключом загрузки.)

## 2. Секреты в GitHub
Репозиторий → Settings → Secrets and variables → Actions → New repository secret. Добавь 4 штуки:
- KEYSTORE_BASE64  — текст из шага 1
- KEYSTORE_PASSWORD — пароль хранилища
- KEY_ALIAS — gravity
- KEY_PASSWORD — пароль ключа

## 3. Сборка
Загрузи содержимое этого проекта в репозиторий → Actions → Build APK and AAB → Run workflow.
Через несколько минут скачай артефакт GravityTower-AAB-for-GooglePlay — внутри файл .aab. Его и загружают в Google Play.
(APK из GravityTower-APK — для установки на свой телефон.) Номер версии растёт сам при каждой сборке.

## 4. Создай приложение в Play Console
Создать приложение → Игра, бесплатное. Затем:
- Тестирование → Закрытое/Рабочая версия → Создать релиз → загрузи .aab
- Главная страница в Google Play: тексты из store/LISTING_RU.txt, иконка store/play-icon-512.png, картинка store/feature-graphic-1024x500.png, скриншоты store/screenshot-*.png
- Контент приложения: рейтинг (анкета), целевая аудитория, «Безопасность данных» → «Данные не собираются», «Реклама» → нет рекламы
- Политика конфиденциальности: ссылка (шаг 5)

## 5. Политика конфиденциальности по ссылке
Файл PRIVACY_POLICY.md впиши свой e-mail и выложи в тот же репозиторий, затем Settings → Pages → Deploy from branch. Адрес вида https://ИМЯ.github.io/РЕПО/PRIVACY_POLICY — укажи в Play Console.

## 6. Важные правила (проверь актуальность в Play Console)
- Новые личные аккаунты обычно должны провести закрытое тестирование (около 12 тестировщиков, 14 дней), прежде чем можно выпустить игру для всех.
- Google требует свежий targetSdk — в проекте уже стоит 36; если Console попросит выше, поменяй targetSdk/compileSdk в app/build.gradle.
- Название и иконка должны быть твоими; не используй чужие персонажи и бренды.
