# Vyachik’s Local Completion

Экспериментальный плагин для IntelliJ IDEA 2026.3.0.1 (build 263.7307.353). Показывает серую подсказку от локальной модели прямо в редакторе; вставка штатной клавишей Tab. Не использует JetBrains AI Assistant, JetBrains Air или облачный API.

## Подготовка

1. В [Vyachik’s Local AI](https://github.com/VyacheslavKuchumov/vyachik-local-ai) подготовь CPU runtime и локальный **Qwen2.5-Coder Base GGUF**. Этот прототип работает с **FIM Qwen**, не со Sweep или Zeta. На CPU начни с 1.5B Base. Веса Qwen указываются вручную; плагин ничего не скачивает.
2. В корне backend-репозитория запусти локальный сервер:

   ```sh
   python3 scripts/autocomplete/serve.py --profile qwen --model /path/to/coder-base.gguf
   ```

3. В этом репозитории на машине с JDK 25 и Gradle 9.2.1: `gradle check buildPlugin`. Загрузки Gradle нужны для **сборки**, не для использования плагина. Затем установи ZIP из `build/distributions/` через **Settings → Plugins → Install Plugin from Disk**. Для sandbox IDE можно использовать `gradle runIde`.
4. В нужном проекте включи **Tools → Local Completion: Enable for This Project**. По умолчанию выключено для каждого проекта, переключатель действует только до закрытия проекта/IDE. Для проверки создай новый файл, набери начало функции и подожди. Если подсказка появилась, Tab вставляет текст. Нет подсказки при выключенном или недоступном backend; нет облачного fallback.

## Границы прототипа

- Endpoint фиксирован: `http://127.0.0.1:17808/v1/completions`, без прокси, редиректов и ключа. Для IDEA на Windows нужен локальный доступ Windows к WSL по тому же адресу. Не открывай сервер на LAN.
- Передаются только максимум 4000 символов до курсора и 1000 после него из текущего файла в открытом редакторе. Плагин не передаёт пути, не читает другие файлы и не ведёт журнал кода или ответов. Учитывай отдельно настройки журналирования своего локального сервера.
- Debounce 300 мс, запрос отменяется с устаревшей сессией; ответ с изменившимся документом/курсорной позицией не подставляется. Время запроса ограничено; ошибочные ответы игнорируются.
- Только вставки Qwen FIM. Next Edit (Sweep/Zeta), редактирование уже написанного и настройка альтернативного порта отложены.
- Точная версия IDEA нужна из-за API inline completion. GUI в Windows/WSL и качество подсказок ещё надо проверить вручную. Не публикуется в Marketplace.

Реализовано независимо на основе [SDK IntelliJ Platform](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html) и [открытых API платформы](https://github.com/JetBrains/intellij-community/blob/6ed3a575e87cbe50ba8c2e3b94a121f9441e2920/platform/platform-impl/codeinsight-inline/src/com/intellij/codeInsight/inline/completion/InlineCompletionProvider.kt).
