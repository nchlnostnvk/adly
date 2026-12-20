# Adly 01 · Отчёт о выполнении

20 декабря 2026 года. Этап ограничен экраном «Сегодня» и отдельным заданием A0.01.04. История ответов не завершает миссию. Озвучка, подсказки, расписание, другие упражнения и разделы не подключались.

## Файлы

| Область | Созданные файлы |
|---|---|
| Проект Android Studio | `.gitignore`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar`, `gradle/wrapper/gradle-wrapper.properties`, `app/build.gradle.kts` |
| Приложение | `app/src/main/AndroidManifest.xml`, `app/src/main/assets/course/Adly_course_ru_de.json` |
| Код в `app/src/main/java/de/adly/` | `Course.kt`, `LessonRepository.kt`, `ProgressDatabase.kt`, `LessonViewModel.kt`, `MainActivity.kt` |
| Ресурсы в `app/src/main/res/` | `drawable/eagle.xml`, `drawable/back.xml`, `values/strings.xml`, `xml/data_extraction_rules.xml` |
| Схема и тесты | `app/schemas/de.adly.ProgressDatabase/1.json`, `app/src/test/java/de/adly/CourseTest.kt`, в `app/src/androidTest/java/de/adly/` файлы `AdlyTestRunner.kt`, `LessonUiTest.kt`, `ProgressTest.kt` |
| Инструкции и отчёт | `README.md`, `docs/ADLY_01_REPORT.md` |

## Проверки

Для сборки использованы JDK 25 из Android Studio, Gradle Wrapper 9.4.1 и SDK 37.0. Поддержка устройств начинается с API 26. Загрузка зависимостей потребовала сети. Повторный запуск с локальным кешем прошёл полностью без сети Gradle.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:connectedDebugAndroidTest
.\gradlew.bat :app:clean :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:processReleaseManifest :app:connectedDebugAndroidTest --offline --continue
```

- Все 6 тестов JUnit прошли. Проверены 4 ступени, 46 миссий по 8 заданий, 4 проверки по 6 заданий, 392 уникальных ID и 13 типов. Проверены связи, индексы, пары, перестановки, UTF-16, переходы бонуса и повреждённые данные.
- Оба инструментальных теста прошли на отдельном эмуляторе API 37. Тест Room повторно открывает файловую базу. Тест Compose использует изолированную базу в памяти, проверяет двойное нажатие, пересоздание Activity, пояснение и новую попытку.
- Lint завершился без ошибок. При проверке с сетью получено 7 предупреждений о доступных обновлениях Gradle и зависимостей.
- В объединённом release-манифесте и в debug APK нет `android.permission.INTERNET`. Содержимое курса в APK побайтово совпадает с `docs/Adly_course_ru_de.json` версии 0.1.0.
- Подпись debug APK проверена через `apksigner verify`. Файл находится в `app/build/outputs/apk/debug/app-debug.apk`.

SHA-256 собранного APK — `2645257ADAB6B22E9966FE9A3DD23861B1C85E9965EC52750555D4752EDCF139`.

## Проверка установленного приложения

На чистом тестовом эмуляторе включены авиарежим и отключён Wi-Fi до установки APK. Сценарий выполнен через ADB с проверкой интерфейса и содержимого тестовой базы.

1. После выбора **bist** процесс принудительно остановлен. При открытии сохранены выбор и порядок вариантов.
2. Двойное нажатие «Проверить» дало одну запись. После остановки процесса и нового запуска сохранились «Пока неверно», ответ и объяснение.
3. После новой попытки с **bin**, поворота экрана и перезапуска показано «Верно!». В базе две записи с разными ID, одна верная, обе без подсказки. Миссия не завершена.
4. При ширине 320 dp и масштабе шрифта 170% проверены прокрутка и доступ к кнопкам. Проверены Tab, Enter и наличие фокуса при включённом TalkBack. Голосовой вывод TalkBack не прослушивался.

При первичной настройке устранены проблемы с кодировкой путей Windows и несовместимостью Espresso 3.5.0 с эмулятором API 37. После добавления класса приложения одна инкрементальная сборка оставила прежний DEX. Чистая сборка и проверка нового APK прошли успешно. Рабочая папка не является Git-репозиторием, поэтому сравнение через Git недоступно.

На физическом телефоне проверка не проводилась. Ручная приёмка владельцем остаётся открытой. Сценарий приведён в [README](../README.md).
