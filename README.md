# CDZ Agent v1 (реальный API)

Android-приложение: решает ЦДЗ в МЭШ через нейросеть в фоне. Первая версия с
полными JSONL-логами всего обмена.

## Что работает в v1

- Реальный API дневника: `https://school.mos.ru/api/family/mobile/v1/profile`,
  `homeworks/short`, запуск теста через `/api/ej/partners/v1/homeworks/launch`.
- Заголовки: `Authorization: Bearer`, `x-mes-subsystem: familymp`, `Profile-Id`,
  `client-type: diary-mobile`, `x-mes-role: student`.
- API плеера ЦДЗ: `https://uchebnik.mos.ru/webtests/exam/rest/secure/challenge/...`
  — старт попытки, вопросы, сдача ответов, завершение, результат.
- Формат сдачи (снят из JS плеера):
  `POST /challenge/task/answer`, `multipart/form-data`, поле `request` =
  `{"challenge_task_id","challenge_attempt_id","answer":{"@answer_type", ...user_answer}}`.
- Парсер заданий из `{challenge_test_groups, challenge_tasks}` с сохранением id вариантов.
  Поддерживаются single, multiple, number, string, order, match, groups и др.
- Настройка ИИ: OpenAI-совместимый шлюз (API ключ) или `opencode serve`
  (бесплатные модели), кнопка проверки соединения.
- Полный лог: `Логи` → `Поделиться`. Каждый HTTP-запрос/ответ, промпт, ответ модели,
  сформированный `user_answer` и результат. Секреты в заголовках маскируются.

## Как пользоваться

1. Ввести токен МЭШ (JWT) и нажать «Сохранить и проверить профиль» — приложение
   само подтянет `Profile-Id`, `Student-Id` и `contingentGuid`.
2. Настроить модель (кнопка «ИИ»), проверить её.
3. «Обновить» — список ЦДЗ за 14 дней назад / 14 дней вперёд.
4. Выбрать задание → «Решить выбранное».
5. Открыть «Логи» и проверить каждый шаг. Если сдача не прошла — прислать лог.

Для отладки можно вписать `Challenge ID` вручную — тогда запуск через launch не нужен.

## Сборка

GitHub Actions: `.github/workflows/build.yml` → артефакт `cdz-agent-apk`.
Локально: `gradle assembleDebug`.

## Источник API

Реальные пути и заголовки найдены в
`https://github.com/ametistik1337/mesh_expressive` и в публичном JS плеера
`https://uchebnik.mos.ru/exam/js/main.module_*.js`.
