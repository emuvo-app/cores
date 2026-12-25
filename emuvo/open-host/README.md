# Emuvo open host

A small base app (MIT) for the open game modules, in place of Emuvo's closed `app`. Pick a game
file and a platform, press «Launch»: the game opens in its engine's process the same way Emuvo
opens it (same Intent extras, `app.emuvo.common`). No licence check, no server, no Google library.

Build: `./gradlew -PmbHost=open :open-host:assembleOpenDebug` (settings.gradle then includes
`open-host` instead of `app`; the export of `tools/publish-open.sh` builds it by default).

## Лицензиялар және архитектура

### Процестер кестесі

| Процесс | Модуль | Ішінде не бар | Лицензия |
|---|---|---|---|
| main | app (Emuvo) / open-host (мұнда) | кітапхана, баптаулар, импорт, дүкен, Play Billing / Integrity / Feature Delivery | app — жабық (All rights reserved); open-host — MIT |
| (барлығы) | common | пауза мәзірі, геймпад, ойын баптаулары, ойын жолдары, сессия файлдары, хост экрандарының атаулары | MIT |
| `:midlet` | app | J2ME Loader, M3G, Mascot Capsule, Sonivox, FFmpegKit, TinySoundFont | Apache-2.0 + EPL-1.0 + LGPL-3.0 + MIT; GPL жоқ |
| `:retro` | game_retro | RetroGameActivity, LibretroDroid, libretro ядролары (mGBA, PCSX ReARMed, ClownMDEmu, bsnes, melonDS DS) | GPL-3.0-or-later |
| `:probe` | game_retro | CoreProbeService (ядро опцияларын оқу) | GPL-3.0-or-later |
| `:ppsspp` | core_psp | PPSSPP қозғалтқышы + Emuvo экраны | GPL-2.0-or-later |
| `:flycast` | core_dc | Flycast қозғалтқышы + Emuvo экраны | GPL-2.0-or-later |
| `:dolphin` | core_dolphin | Dolphin қозғалтқышы (UI-ы қысқартылған) + Emuvo экраны | GPL-2.0-or-later |
| `:play` | core_ps2 | Play! қозғалтқышы + Emuvo экраны | BSD-2-Clause (+ GPL-3.0 желім код) |
| `:armsx2` | core_ps2_armsx2 | ARMSX2 ядросы + Emuvo Vulkan фронтенді | GPL-3.0-or-later (фронтенд MIT) |
| `:n64` | core_n64 | Mupen64Plus-Next + GLideN64 + Emuvo фронтенді | GPL-2.0 + MIT; GPL-3.0 коды жоқ |

Толық кесте және нұсқалар: `docs/licences.md`.

### Неге бөлінген

* Бір-бірімен біріктіруге болмайтын лицензиялар (жабық код, GPL-2.0-only, GPL-3.0, EPL) бір
  процесте де, бір модульде / dex-те де бірге жүрмейді. Әр бөліктің өз лицензиясы бар.
* Процестер тек қарапайым деректермен сөйлеседі: Intent extras (ойын жолы, id, атауы, платформа,
  опциялар — жолдар түрінде) және файлдар (сақтаулар, state-тер, ойын уақыты, сессия файлдары).
  Ортақ класс та, байланыстырылған (linked) код та жоқ.
* Ойын модульдері (game_retro, core_*) тек `common`-ды (MIT) және Android SDK / ашық
  кітапханаларды қолданады; хост экрандарын атауы бойынша ашады (AppScreens). Сондықтан оларды
  жабық `app`-сыз, осы open-host-пен құрастыруға болады.
* Google Play кітапханалары тек main процесінде іске қосылады; ойын процесінде де, `:midlet`-те
  де жүктелмейді.

### licence-rules қалай іске қосылады

`tools/ci/licence-rules.sh` бөлудің сақталғанын тексереді, бір ереже бұзылса — тест құлайды:

* (a) ойын модульдері жабық кодты қолданбайды;
* (b) main модульде бөгде GPL коды жоқ;
* (c) ойын процесінде және `:midlet`-те Google Play кітапханасы жүктелмейді;
* (d) main модульдің Emuvo файлдарында GPL жолы жоқ;
* (e) `:n64`-те AndroidX / Material / Kotlin / com.google класы жоқ, ойын процесінде main
  модуль класы жоқ (ProcessRules.checkClasses — процестің шын жүктеген кластары, heap dump-тан);
* (f) R8 қосылған (minified) AAB-та бөлу сақталған: game_retro / core_* dex-терінде
  `ru.playsoftware.j2meloader.*`, `javax.microedition.*`, billing / Play / gms кластары жоқ, ал
  base dex-те GPL кластары (LibretroDroid, ядролар, қозғалтқыштардың Java/Kotlin кластары) жоқ.
  R8 класты модуль шекарасынан көшірсе, біріктірсе немесе inline етсе (mapping.txt бойынша),
  тест құлайды (`tools/ci/r8_split_check.py`).

Іске қосу:

```sh
# жергілікті: APK, тест-тег және шығыс папкасы (міндетті емес)
bash tools/ci/licence-rules.sh [app.apk] [tag] [out-dir]

# (f) үшін minified AAB және оның mapping.txt-і
MB_R8_AAB=app-play-release.aab MB_R8_MAPPING=mapping.txt bash tools/ci/licence-rules.sh app.apk "" out
```

CI-да: `MODE=check`, `CHECK=licence-rules` (Emuvo Mac CI). `MODE=build` release AAB-ты
жинағаннан кейін licence-rules-ті (f) тексерісімен өзі іске қосады (`licence-rules-release/`).
`MB_MINIFY_DEBUG=true` R8 қосылған debug құрастыруын береді (тест хуктары бар, release-ке ұқсас):
`ProcessRules.checkClasses` тесттері осымен де жүреді.
