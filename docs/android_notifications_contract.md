# Kontrakt dla aplikacji Android: poziom ważności powiadomień (`level`)

Stan: 2026-11-30. Dokument samodzielny, dla sesji pracującej w `PersonalNotificator`. Zastępuje
`alarm_level_contract.md`. Protokół PV bez zmian: `pv_snapshot_ws_contract.md`.

**Cel:** budzik dzwoni tylko przy awariach, bez analizowania treści. Backend **nie wysyła** listy typów — aplikacja
buduje ją sama z powiadomień, jak dziś.

**Wdrożenie:** backend przed aplikacją. Ze starszym backendem aplikacja działa bez błędów, ale budzik nie zadzwoni.

## 1. Protokół

```json
{"entityFriendlyName":"falownik","type":"falownik","msg":"błąd","timestamp":"1796023499","level":"error"}
```

- `level`: `error` = awaria, `info` = wszystko inne. Tylko te dwie wartości.
- Brak pola, `null` lub inna wartość → traktować jak `info`.
- Poziom ustala backend. Aplikacja nie parsuje `msg`.
- Retransmisja niesie poziom z chwili wysłania; wpisy sprzed wdrożenia mają `info`.
- Wiadomości techniczne (`ws_ping`, FCM `reconnect_request`) mają zawsze `info`.

Co dziś wysyła `error` (informacyjnie, nie kodować w aplikacji):

| `type` | `error` | `info` |
|---|---|---|
| `pompa awaria` | `kod N: opis` (każdy kod ≠ 0) | — |
| `falownik` | `błąd`, `błąd trwały` | `uruchomiony`, `wyłączony`, `nieznany stan (…)` |
| `kopia zapasowa` | `NOK` | `OK`, `zaległy` |
| pozostałe | — | wszystko |

Powrót pompy do kodu 0 nie wysyła nic. Ten sam błąd może przyjść ponownie po zaniku łączności pompy (z nowym
`timestamp`, więc to nie duplikat).

## 2. Lista typów

1. Typ dopisuje się przy zapisie powiadomienia (`ensureDefault`), jeśli go nie ma. **Nowy typ ma zawsze włączone
   wszystko**, niezależnie od `level`:

   | Ustawienie | Nowy typ | Kiedy działa |
   |---|---|---|
   | TTS (`enabled`) | włączone | każde powiadomienie |
   | Powiadomienie systemowe (`notifyEnabled`), widoczne na opasce | **włączone** | każde powiadomienie, `info` i `error` |
   | Budzik (`alarmEnabled`) | **włączony** | tylko `error` |

2. Zmiana to `alarmEnabled = true` i `notifyEnabled = true` przy tworzeniu wiersza. Wartości ustawić w Kotlinie;
   adnotacji `@ColumnInfo(defaultValue = "0")` przy `notifyEnabled` nie ruszać i nowej przy `alarmEnabled` nie
   dodawać — inaczej zmieni się schemat Room i potrzebna będzie migracja.
3. Istniejących wierszy nie zmieniać, także przy aktualizacji aplikacji. Gdy użytkownik wyłączy budzik
   lub powiadomienie systemowe, kolejne powiadomienie **nie włączy ich** ponownie.
4. Kosz zostaje. Usuwa wiersz typu; następne (nowe, nie zduplikowane) powiadomienie tworzy go według punktu 1.
   Wiersz ma powstać **przed** odczytem `typePref` w `onStartCommand` (dziś tak jest) — inaczej pierwszy `error`
   nie zadzwoni.
5. Nie dopisywać typów technicznych: `reconnect_request`, `websocket`, `usługa`, pusty. **Typ techniczny bez wiersza
   jest cichy:** bez TTS, powiadomienia systemowego i budzika. Warunek TTS jest dziś `typePref?.enabled != false`, więc
   brak wiersza oznaczałby czytanie na głos bez możliwości wyłączenia. Dotyczy wyłącznie typów technicznych.
   Zapis (`save`) i obsługa `reconnect_request` (połączenie WS) działają bez zmian.
6. Wiersze typów technicznych istniejące przed aktualizacją zostają z ustawieniami użytkownika. Po usunięciu koszem
   nie wracają, a typ staje się cichy.

## 3. Budzik

| Ikonka budzika przy typie | `level=error` | `level=info` |
|---|---|---|
| włączona | **dzwoni** | nie dzwoni |
| wyłączona | nie dzwoni | nie dzwoni |

1. Zostaje obecna ikonka i pole `alarmEnabled`. Bez zmiany schematu Room i bez migracji.
2. Warunek w `NotificationForegroundService.onStartCommand`:
   `typePref?.alarmEnabled == true && level == "error"` (dziś samo `alarmEnabled`).
3. `level` przenieść przez całą drogę: `WebSocketService.handleNotification` → extra w `Intent` → `onStartCommand`.
4. Bez limitu wieku: zaległe powiadomienie z retransmisji dzwoni tak samo jak bieżące.
5. `level` nie wchodzi do `NotificationEntity.computeHash`. Duplikat nadal nie uruchamia budzika.
6. TTS i powiadomienie systemowe nie zależą od `level`.

## 4. Przypadki do sprawdzenia

| # | Sytuacja | Oczekiwane |
|---|---|---|
| 1 | Budzik włączony, `error` | dzwoni |
| 2 | Budzik włączony, `info` | nie dzwoni |
| 3 | Budzik wyłączony, `error` | nie dzwoni |
| 4 | Budzik włączony, brak pola `level` | nie dzwoni, brak wyjątku |
| 5 | Budzik włączony, zaległe `error` sprzed kilku godzin | dzwoni |
| 6 | To samo powiadomienie drugi raz, raz z `level`, raz bez | jeden wpis, najwyżej jeden budzik |
| 7 | Pierwsze powiadomienie typu: `error` | typ na liście, budzik **dzwoni od razu**, powiadomienie systemowe (opaska) |
| 8 | Pierwsze powiadomienie typu: `info`, potem `error` | typ z budzikiem włączonym; dzwoni dopiero `error` |
| 9 | Typ z budzikiem wyłączonym przez użytkownika, kolejny `error` | nie dzwoni, budzik zostaje wyłączony |
| 10 | Kosz, potem nowe powiadomienie tego typu | typ wraca z włączonym budzikiem i powiadomieniem systemowym |
| 11 | Aktualizacja aplikacji | ustawienia istniejących typów bez zmian |
| 12 | FCM `reconnect_request` | łączy WS; nie dopisuje typu; bez wiersza: brak TTS, powiadomienia systemowego i budzika |
| 13 | Nowy typ, `info` | powiadomienie systemowe (opaska) i TTS, budzik nie dzwoni |
| 14 | Użytkownik wyłączył powiadomienie systemowe typu, kolejne powiadomienie | brak powiadomienia systemowego |
| 15 | `auth_ok` / heartbeat (`usługa`, `websocket`) bez wiersza | cisza, brak typu na liście |

## 5. Świadome ograniczenia

- Typy istniejące przed aktualizacją zachowują stan budzika i powiadomienia systemowego; użytkownik włącza je ręcznie.
- Po reinstalacji każdy typ dopisze się z włączonym powiadomieniem systemowym, więc opaska będzie wibrować także przy
  częstych typach (`światło`, `pompa stan`), dopóki użytkownik ich nie wyłączy.
- `FullScreenAlarmWarning` (pokazywane, gdy jakikolwiek typ ma budzik) będzie po zmianie widoczne niemal zawsze, jeśli
  brakuje uprawnienia. To zamierzone: bez niego budzik nie pokaże się na pełnym ekranie.
- Ikonka budzika przy typie, który nigdy nie wysyła `error` (np. `ruch`), nic nie robi.
- Ustawienia są tylko na telefonie.
