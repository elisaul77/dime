# 💬 Dime

![Banner](docs/banner.png)

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84.svg?logo=android&logoColor=white)](https://developer.android.com/)
[![Java](https://img.shields.io/badge/Java-sin%20layouts%20XML-e76f00.svg?logo=openjdk&logoColor=white)](app/src/main/java/com/eli/dime)
[![LiteRT-LM](https://img.shields.io/badge/local-LiteRT--LM%200.18.1-4285f4.svg)](https://github.com/google-ai-edge/LiteRT-LM)
[![Claude](https://img.shields.io/badge/nube-API%20de%20Claude-8a63f0.svg)](https://docs.anthropic.com/)

[![GitHub Sponsors](https://img.shields.io/badge/GitHub-Sponsors-pink?style=for-the-badge&logo=githubsponsors)](https://github.com/sponsors/elisaul77)
[![PayPal](https://img.shields.io/badge/PayPal-Donate-blue?style=for-the-badge&logo=paypal)](https://paypal.me/eflorezp)
[![Buy Me A Coffee](https://img.shields.io/badge/Buy%20Me%20A%20Coffee-Support-yellow?style=for-the-badge&logo=buymeacoffee)](https://buymeacoffee.com/elisaul77)

Creado y mantenido por **[Eli Saul Florez Perez (@elisaul77)](https://github.com/elisaul77)**, con asistencia de Claude.

**La pantalla de inicio de tu teléfono es un chat.** Dime es un launcher para
Android: en vez de una cuadrícula de iconos, le escribes o le hablas y él abre
la app, llama, pone la alarma o te lee las notificaciones. El cerebro puede ser
Claude por API o un modelo que corre en el propio teléfono, sin internet.

```
tú: "escríbele a Laura que ya voy"
        │
        ▼
   cerebro (nube o local) ──► decide: buscar_contacto, enviar_whatsapp
        │                                   │
        │◄──────── resultado ───────────────┘  Dime lo ejecuta en el teléfono
        ▼
dime: "Listo, te lo dejé escrito; dale enviar."
```

*El banner es una ilustración, no una captura.*

---

## 🚀 Puesta en marcha

Necesitas el SDK de Android (plataforma 34), **JDK 17** para ejecutar Gradle,
**JDK 21** para compilar (la librería de modelos locales viene en bytecode de
Java 21) y Gradle 8.4. El repositorio no trae *wrapper*.

```bash
git clone https://github.com/elisaul77/dime.git
cd dime
export ANDROID_HOME=/ruta/a/tu/android-sdk
gradle assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Si Gradle no encuentra el JDK 21, indícale dónde está con
`-Porg.gradle.java.installations.paths=/ruta/al/jdk-21`.

Al abrirla:

1. Toca el botón de ajustes (arriba a la derecha) y elige el **cerebro**.
2. **Nube:** pega tu API key de Anthropic. **Local:** descarga un modelo desde
   la misma pantalla (solo por wifi) o importa un archivo `.litertlm`.
3. Pulsa **«Fijar Dime como pantalla de inicio»**.
4. Concede los permisos a medida que los pida: contactos, calendario,
   notificaciones.

Sin cerebro configurado sigue sirviendo de launcher: escribe el nombre de una
app y aparece para abrirla, sin pasar por ningún modelo.

---

## 🤔 Qué es y qué no

**Es un launcher**, no una app de chat más. Reemplaza la pantalla de inicio:
reloj, batería, cajón de apps con buscador, accesos a tus apps más usadas y
avisos de notificaciones, todo alrededor de una conversación.

**No actúa a tus espaldas.** Las acciones con consecuencias se dejan
preparadas para que tú las confirmes: el mensaje de WhatsApp queda escrito y tú
pulsas enviar; desinstalar una app abre el diálogo del sistema.

**No es un asistente con acceso total.** Solo puede hacer lo que hay en su
lista de herramientas, y cada una pide el permiso de Android que necesita en el
momento de usarla.

---

## 🧠 Arquitectura

La regla es una sola: **el modelo decide, el teléfono ejecuta**. El modelo
nunca toca el sistema; devuelve el nombre de una herramienta y sus argumentos,
Dime la corre y le entrega el resultado para que redacte la respuesta.

```mermaid
graph TD
    U["Tú<br/>texto o voz"] --> M["MainActivity<br/>chat, cajón de apps, ajustes"]
    M -->|"coincide con una app"| L["Apps.launch<br/>sin modelo"]
    M -->|"cualquier otra cosa"| B["Brain<br/>prompt + fecha + memoria"]
    B -->|"modo nube"| C["API de Claude<br/>bucle de tool use"]
    B -->|"modo local"| LB["LocalBrain<br/>LiteRT-LM, GPU o CPU"]
    C -->|"herramienta + argumentos"| T["Tools / MoreTools"]
    LB -->|"herramienta + argumentos"| T
    T -->|"intents, proveedores de contenido, APIs públicas"| A["Android"]
    T -->|"resultado"| B
    B -->|"respuesta"| M
```

| Archivo | Qué hace |
|---|---|
| [`MainActivity.java`](app/src/main/java/com/eli/dime/MainActivity.java) | Toda la interfaz, construida en código: burbujas, cabecera, cajón de apps, voz, fondo y ajustes |
| [`Brain.java`](app/src/main/java/com/eli/dime/Brain.java) | Prompt del sistema, historial y bucle de herramientas contra la API de Claude |
| [`LocalBrain.java`](app/src/main/java/com/eli/dime/LocalBrain.java) | Carga del modelo `.litertlm` y conversación en el dispositivo |
| [`LocalModels.java`](app/src/main/java/com/eli/dime/LocalModels.java) | Catálogo, descarga e importación de modelos |
| [`Tools.java`](app/src/main/java/com/eli/dime/Tools.java) · [`MoreTools.java`](app/src/main/java/com/eli/dime/MoreTools.java) | Esquemas y ejecución de las 30 herramientas |
| [`Apps.java`](app/src/main/java/com/eli/dime/Apps.java) | Índice de apps instaladas, búsqueda y las más usadas |
| [`NotifListener.java`](app/src/main/java/com/eli/dime/NotifListener.java) | Lectura y limpieza de notificaciones |
| [`Store.java`](app/src/main/java/com/eli/dime/Store.java) | Preferencias: cerebro, modelo y API key |

### Los dos cerebros

| | Nube | Local |
|---|---|---|
| Motor | API de mensajes de Anthropic | [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) 0.18.1 |
| Modelos | Claude Haiku, Sonnet, Opus o Fable | Gemma 4 E2B (2,6 GB) o Qwen3 0.6B (0,6 GB) |
| Internet | Sí | Solo para descargar el modelo |
| Herramientas | Las 30 | 12 esenciales, para no saturar un modelo pequeño |
| Coste | Tu API key | Ninguno |

El modo local intenta primero la GPU. Si la carga falla o cierra la app, lo
recuerda y la siguiente vez arranca por CPU en lugar de entrar en un bucle de
cierres. El modelo se libera de memoria a los diez minutos de salir de Dime.

### Herramientas

| Grupo | Herramientas |
|---|---|
| Apps | `abrir_app`, `buscar_apps`, `desinstalar_app` |
| Comunicación | `llamar`, `enviar_whatsapp`, `enviar_sms`, `enviar_correo`, `buscar_contacto` |
| Tiempo | `crear_alarma`, `crear_temporizador`, `crear_evento`, `leer_agenda` |
| Teléfono | `estado_telefono`, `linterna`, `volumen`, `brillo`, `abrir_ajustes`, `abrir_camara` |
| Multimedia | `control_multimedia`, `reproducir_musica` |
| Notificaciones | `leer_notificaciones`, `limpiar_notificaciones` |
| Información | `buscar_web`, `clima`, `wikipedia`, `abrir_mapa` |
| Texto | `copiar`, `compartir` |
| Memoria | `recordar`, `olvidar` |

Añadir una es escribir su esquema y un `case` en `MoreTools.java`.

### Memoria

Dentro de una conversación, el cerebro ve todo el historial. Pasados veinte
minutos sin uso empieza una conversación nueva. Lo que le pidas recordar de
forma permanente («mi mamá es Rosa») se guarda con `recordar` y se añade al
prompt en cada conversación.

---

## 🔒 Privacidad

- **Modo local:** la conversación no sale del teléfono.
- **Modo nube:** cada mensaje, y el resultado de las herramientas que se usen
  (por ejemplo, el texto de tus notificaciones si pides leerlas), se envía a la
  API de Anthropic con tu propia clave.
- `clima` consulta [Open-Meteo](https://open-meteo.com/) y `wikipedia` consulta
  Wikipedia, en cualquiera de los dos modos.
- La API key, la memoria, el historial y el fondo viven en el almacenamiento
  privado de la app. No hay servidor propio ni telemetría.

Proyecto independiente, sin afiliación con Anthropic ni Google.

---

## 🗺️ Lo que falta

- **Probarlo en más teléfonos.** Se desarrolló sobre un solo dispositivo.
- **Firma estable.** El APK se firma con la clave de depuración, así que Play
  Protect puede avisar al instalarlo.
- **Modelos compartidos.** Cada app con LiteRT-LM guarda su propia copia del
  modelo; no hay una carpeta común.
- **Varias acciones seguidas.** Android puede bloquear la segunda app que se
  intenta abrir en un mismo turno.
- **Responder notificaciones** desde el chat, con confirmación.

---

## 🤝 Contribuir

Se agradecen los informes de fallo que digan **qué teléfono y versión de
Android** usas y **qué cerebro** tenías activo. Ver [FUNDING.md](FUNDING.md)
para otras formas de aportar.

## 📄 Licencia

MIT — ver [LICENSE](LICENSE).
