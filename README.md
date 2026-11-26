# Nyrox para Android

La app de [Nyrox Launcher](https://nyroxlauncher.com) para Android: la misma ventana y las
mismas funciones que el launcher del ordenador, para jugar a Minecraft: Java Edition en el
móvil, en los mismos servidores, con tus amigos de Nyrox.

- **Descarga:** <https://nyroxlauncher.com/android>
- **Web:** <https://nyroxlauncher.com>
- **Discord:** <https://nyroxlauncher.com/discord>

> **No es un producto oficial de Minecraft.** No está aprobado por Mojang ni por Microsoft,
> ni tiene relación con ellos. Para jugar hace falta una cuenta de Microsoft con
> Minecraft: Java Edition. El juego se descarga de los servidores oficiales de Mojang.

## Basada en Amethyst

Esta app es una versión modificada de
[Amethyst](https://github.com/AngelAuraMC/Amethyst-Android), la continuación de
PojavLauncher, que se publica con la licencia LGPL-3.0. Parte de su commit
[`9423d605`](https://github.com/AngelAuraMC/Amethyst-Android/commit/9423d6054115767b56de7ed0b83ed18fc1eba3c2)
(23/11/2026). Todo lo que hace que Minecraft: Java Edition funcione en Android es trabajo de
Amethyst y de los proyectos en los que se apoya: sus créditos siguen en la app. Su README
original está en [`AMETHYST-README.md`](AMETHYST-README.md).

Lo que cambia Nyrox:

- **La pantalla de Nyrox**: `com.nyroxlauncher.NyroxFragment`, un WebView con la interfaz
  de Nyrox, que es la pantalla principal; `NyroxBridge`, el puente entre esa interfaz y
  Java (ficheros, red, el Keystore); y `NyroxJuego`, que pasa a Amethyst la cuenta y la
  instancia al jugar.
- **El inicio de sesión de Microsoft** usa el identificador de aplicación de Nyrox, con
  código de dispositivo, en vez del del launcher oficial de Minecraft.
- **Sin cuentas offline ni modo demo**: para jugar hace falta tener el juego.
- **Entrar directo en un servidor** («Unirme») con `--quickPlayMultiplayer`.
- El nombre, el icono y los textos.

## La interfaz

`app_pojavlauncher/src/main/assets/nyrox/` es la interfaz de Nyrox Launcher, **compilada**
desde el código del launcher del ordenador, que no es público. **No está bajo la LGPL**:
© Nyrox Launcher, todos los derechos reservados. Va aquí, tal cual va en la app, para que
la app se pueda compilar, modificar y volver a montar con ella.

## Compilar

Hace falta el SDK de Android (plataforma 37, build-tools 37 y el NDK 27.3.13750724) y los
JDK 8 y 21.

1. El Java para Android de Amethyst en `app_pojavlauncher/src/main/assets/components/jre/`,
   como explica [`AMETHYST-README.md`](AMETHYST-README.md).
2. `./gradlew :app_pojavlauncher:assembleDebug`

Con `-PnyroxAbi=arm64-v8a` sale solo para esa arquitectura, como la que se reparte. La de
prueba se firma con la clave de depuración. La que se baja de nyroxlauncher.com va firmada
con la clave de Nyrox, que no está aquí: la huella SHA-256 de su certificado es
`CE:E4:17:8C:4D:00:B8:E6:27:1A:1B:CC:7E:4C:E5:BB:0C:00:E6:75:11:56:71:2D:FB:1F:9D:68:29:71:58:26`.

**Si haces tu propia versión**, usa tu propio identificador de aplicación de Azure
(`Nyrox.CLIENT_ID`), que el de Nyrox es solo para Nyrox, y otro nombre y otro icono.

## Licencias

- **LGPL-3.0**, como Amethyst: [`LICENSE`](LICENSE), que se apoya en la GPL-3.0,
  [`COPYING`](COPYING). Salvo la interfaz de `assets/nyrox`, como se dice arriba.
- **El Java para Android** que lleva la app es el que compila Amethyst, OpenJDK (GPL-2.0 con
  la excepción de classpath). Su código: <https://github.com/AngelAuraMC/openjdk-build-multiarch>
  y <https://github.com/AngelAuraMC/angelauramc-openjdk-build>.
- Las librerías de `app_pojavlauncher/libs` y los submódulos, cada una con la suya.

## Contacto

<contacto@nyroxlauncher.com> · <https://nyroxlauncher.com/discord>

---

**English.** Nyrox Launcher for Android: a modified version of
[Amethyst](https://github.com/AngelAuraMC/Amethyst-Android) (LGPL-3.0) that runs the Nyrox
Launcher interface in a WebView and plays Minecraft: Java Edition with a Microsoft account
that owns the game. Download it from <https://nyroxlauncher.com/android>. The compiled
interface in `assets/nyrox` is not covered by the LGPL. Not an official Minecraft product;
not approved by or associated with Mojang or Microsoft.
