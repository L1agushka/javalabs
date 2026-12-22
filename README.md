# Склад партий товаров

Вариант 5. Для запуска нужны JDK 21 и Gradle Wrapper. Выполняйте команды из корня проекта.

| Режим | PowerShell |
| --- | --- |
| ЛР1–ЛР4, локальное окно | `.\gradlew.bat :client:runLegacy` |
| ЛР5, JavaFX и Spring Boot в одном процессе | `.\gradlew.bat :desktop:run` |
| ЛР6, сервер в первой вкладке | `.\gradlew.bat :server:bootRun` |
| ЛР6, Ktor-клиент во второй вкладке | `.\gradlew.bat :client:run` |
| Проверки | `.\gradlew.bat spotlessCheck test` |

На Linux и macOS вместо `.\gradlew.bat` используйте `./gradlew`.

Сервер по умолчанию слушает `http://127.0.0.1:8080`. Для порта 8081 передайте серверу
`--args="--server.port=8081"`, а клиенту `--args="--server=http://127.0.0.1:8081"`.
Данные хранятся в памяти. Для загрузки примера используйте `data.csv`.
