# Отчёт о переносе WaypointMod на Minecraft 26.3

## 1. Целевая версия и источники

Проверка выполнена 5 декабря 2026 года. В официальном манифесте Mojang `latest.release` указывает на **26.3**, а `latest.snapshot` — на `26.4-rc-1`. Проект перенесён с Minecraft 26.2 на 26.3. [Манифест Mojang](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json) · [Релиз Mojang](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-3)

Версии инструментов сверены с метаданными Fabric и фактически разрешены Gradle. Для Loom 1.19.7 в метаданных указаны Java 25 и Gradle Plugin API 9.8. [Fabric для 26.3](https://www.fabricmc.net/2026/09/15/263.html) · [Fabric Meta для 26.3](https://meta.fabricmc.net/v2/versions/loader/26.3) · [Fabric API Maven](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml) · [Метаданные Loom 1.19.7](https://maven.fabricmc.net/net/fabricmc/fabric-loom/1.19.7/fabric-loom-1.19.7.module) · [Gradle 9.8.2](https://services.gradle.org/versions/9.8.2)

## 2. Версии

| Компонент | До | После |
| --- | --- | --- |
| Minecraft Java Edition | 26.2 | 26.3 |
| Java | 25 | 25, использован локальный JDK 25.0.4 |
| Gradle Wrapper | 9.5.1 | 9.8.2 |
| Fabric Loom | 1.17.20 | 1.19.7 |
| Fabric Loader | 0.19.3 | 0.20.1 |
| Fabric API | 0.159.0+26.2 | 0.169.0+26.3 |
| Версия WaypointMod | 1.3.2 | 1.3.2 |

Проект использует официальные имена классов и методов Minecraft, плагин `net.fabricmc.fabric-loom` и раздельные source sets `main` и `client`. WaypointMod остаётся клиентским модом с идентификатором `waypointmod` и Maven group `com.example.waypoint`. Сторонних модов и дополнительных обязательных библиотек в проекте нет. Настройка GitHub Actions уже использует Java 25 и Gradle Wrapper.

## 3. Изменённые файлы

- `build.gradle`, `gradle.properties`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradlew`, `gradlew.bat` — обновлены инструменты, синхронизированы метаданные сборки и добавлен отдельный source set клиентского теста.
- `src/main/resources/fabric.mod.json` — ограничения на Minecraft, Loader и Fabric API формируются из версий сборки.
- `WaypointGui.java`, `WaypointHud.java` — ввод использует новые константы Minecraft. Прежние клавиши M, B, Page Up и Page Down сохранены.
- `WaypointRenderPipeline.java` — обновлены импорты RenderPearl, получение скомпилированного pipeline и событие отрисовки указателей.
- `ClientAdvancementsMixin.java`, `waypoint.mixins.json` — обработка прогресса перенесена на конец `ClientAdvancements.update`. Прежний `ClientboundUpdateAdvancementsPacketMixin.java` удалён после замены инъекции.
- `WaypointAutoPoints.java`, `WaypointStorage.java` — точка спавна читается из данных клиентского мира. Ключ одиночного мира получает seed из настроек интегрированного сервера, а записи с прежним ключом по пути продолжают читаться.
- `src/main/resources/assets/waypointmod/lang/ru_Ru.json` переименован в `ru_ru.json` для загрузки русской локализации по стандартному коду языка.
- `src/gametest/java/com/example/waypoint/WaypointClientGameTest.java`, `src/gametest/resources/fabric.mod.json` — автоматизированный игровой сценарий. Его классы и метаданные отделены от распространяемого JAR.

## 4. API, mixins, рендер и данные

Схема mappings осталась прежней. По байткоду 26.3 подтверждено, что `ClientPacketListener.handleUpdateAdvancementsPacket` проверяет поток перед вызовом `ClientAdvancements.update(ClientboundUpdateAdvancementsPacket)`. Единственная активная инъекция использует полный дескриптор, точку `TAIL` и новый аксессор `progress()`. Выдача достижения в тестовом мире подтвердила создание метки через эту инъекцию. Access wideners и class tweakers самого мода отсутствуют.

В 26.3 Fabric вызывает `AFTER_TRANSLUCENT_FEATURES` внутри открытого прохода при классической прозрачности. Клиентский тест воспроизвёл исключение при попытке открыть второй проход. Отрисовка перенесена на `END_MAIN`, где основной проход закрыт. Геометрия, цвета, затухание, ограничение дальности и проверка глубины сохранены. HUD и компас продолжают использовать `HudElementRegistry`.

Путь `config/waypointmod-waypoints.json`, поля JSON, ключи измерений, сетевых серверов и одиночных миров с seed сохранены. Запись старого формата с ключом `sp:<путь>` сопоставляется с тем же каталогом при загрузке. Существующий JSON читается без фонового переписывания ключей. Для старой записи без seed идентификация по-прежнему зависит от совпадения пути.

## 5. Проверка функций

| Сценарий | Результат |
| --- | --- |
| Запуск клиента и загрузка изолированного одиночного мира | Пройдена |
| Список меток по M и редактор быстрой метки по B | Пройдена |
| `/wp set` | Пройдена |
| Координаты, цвет и избранное после сохранения и повторной загрузки JSON, включая старый ключ по пути | Пройдена |
| Автометки `FirstJoin`, `WorldSpawn`, `Stronghold`, `Entered_the_nether`, `LastDeath` | Пройдена |
| Компас и 3D-указатели в мире на OpenGL, включая кадр после включения улучшенной прозрачности | Пройдена, проверены снимки экрана |
| Остальные подкоманды `/wp`, поиск, вкладки, сохранение из редактора, все переключатели HUD, Page Up и Page Down, лимит меток смерти | Не проверены функционально |
| Отправка и импорт ссылок `WP|…` в сетевом чате, подключение и переподключение к ванильному или Paper-серверу | Не проверены |
| Запуск с Vulkan, пользовательский мир после обновления и полный перезапуск с прежним пользовательским профилем | Не проверены |
| Отдельный dedicated server для мода, datagen | Неприменимы. Мод клиентский. Класс datagen не содержит провайдеров и не зарегистрирован как entrypoint. |

## 6. Команды и результаты

- `java -version` с локальным JDK и `gradlew.bat --version` подтвердили JDK 25.0.4 и Gradle 9.8.2.
- Исходный `gradlew.bat build` для 26.2 завершился успешно. Исходные модульные тесты отсутствовали.
- `gradlew.bat tasks --all` подтвердил доступность задач запуска и генерации исходников.
- `gradlew.bat genSources` сгенерировал common и client-only исходники 26.3 после закрытия тестового клиента, державшего JAR открытым на Windows.
- `gradlew.bat clean build runClientGameTest --stacktrace --console=plain` прошёл. Игровой тест использует `build/run/clientGameTest` и показывает результаты рендера в каталоге `screenshots` внутри этого профиля.
- `runClient` в отдельном каталоге `.gradle/waypoint-port-smoke` дошёл до главного меню. Отдельный запуск через Loom `ClientProductionRunTask` загрузил распространяемый мод с Fabric API, вошёл в одиночный тестовый мир и завершился штатно.
- В клиентских логах были сообщения Minecraft о тестовом значении анизотропии, постэффекте `minecraft:end_of_frame`, недоступности Realms/авторизации в локальном профиле и об одном сворачивании окна. В успешных проверках ошибок применения mixin и сбоев рендера мода не обнаружено.

## 7. Распространяемый JAR и повторение проверок

**`build/libs/WaypointMod-1.3.2.jar`**. Внутри проверены `fabric.mod.json`, конфигурация mixin, классы мода, ресурсы и русская локализация. Для установки поместите этот JAR и Fabric API 0.169.0+26.3 в `mods` клиента Minecraft 26.3 с Fabric Loader 0.20.1 и Java 25.

Для сборки укажите локальный JDK 25 через `JAVA_HOME` или `PATH` и запустите `gradlew.bat clean build` на Windows или `./gradlew clean build` на Linux/macOS. Игровой тест запускается отдельно задачей `runClientGameTest` в графической среде. Обычная задача `runClient` запускает dev-клиент проекта.

## 8. Оставшиеся ограничения проверки

Автоматизированный сценарий проверяет основные пути миграции. Сетевая совместимость, Vulkan и оставшиеся действия интерфейса требуют отдельных проверок. Пользовательские сохранения и конфигурации для тестов не использовались.
