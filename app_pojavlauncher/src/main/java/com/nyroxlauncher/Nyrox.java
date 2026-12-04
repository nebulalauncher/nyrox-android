package com.nyroxlauncher;

import android.app.ActivityManager;
import android.content.Context;

import com.google.gson.Gson;

import net.kdt.pojavlaunch.JMinecraftVersionList;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Lo que es de Nyrox en la versión para Android (ESTADO de LauncherMC, §73 y §74).
 *
 * Esta app parte de Amethyst (LGPL-3.0), que inicia sesión con el identificador
 * del launcher oficial de Minecraft. Nyrox no puede hacer eso: tiene el suyo,
 * aprobado por Mojang, y entra con él, como el launcher de escritorio
 * (src/main/services/msAuth.ts): código de dispositivo de Microsoft, Xbox y
 * Minecraft.
 */
public final class Nyrox {
    private Nyrox() {}

    /**
     * La versión de Nyrox que lleva dentro: la página del móvil es la misma del
     * ordenador, así que va con su número.
     */
    public static final String VERSION = "0.2.9";
    public static final int VERSION_CODIGO = 209;

    /**
     * Las herramientas de depuración del WebView (chrome://inspect), solo en las de
     * prueba: la que se reparte (release) las lleva apagadas (§75).
     */
    public static final boolean DEPURAR = net.kdt.pojavlaunch.BuildConfig.DEBUG;

    /** El identificador de Azure de Nyrox: el mismo que BUNDLED_AZURE_CLIENT_ID del escritorio. */
    public static final String CLIENT_ID = "d4b01f88-f906-41ac-98bb-86a213384c94";

    /** Lo que se le pide a Microsoft: entrar en Xbox Live, y poder renovar sin volver a preguntar. */
    public static final String SCOPE = "XboxLive.signin offline_access";

    /** El inicio de sesión de cuentas personales de Microsoft, la versión 2 (la de Azure). */
    public static final String OAUTH = "https://login.microsoftonline.com/consumers/oauth2/v2.0";

    /** La web de Nyrox. */
    public static final String WEB = "https://nyroxlauncher.com";

    /**
     * Si el launcher se queda abierto mientras se juega. Amethyst lo cierra siempre
     * para dejarle la memoria al juego; con 6 GB o más sobra para los dos, y así
     * tus amigos te ven jugando y te llegan sus mensajes.
     */
    public static boolean mantenerLauncher(Context context) {
        ActivityManager gestor = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (gestor == null) return false;
        ActivityManager.MemoryInfo memoria = new ActivityManager.MemoryInfo();
        gestor.getMemoryInfo(memoria);
        return memoria.totalMem >= 5_500L * 1024 * 1024;
    }

    /**
     * Entrar directo en un servidor al abrir el juego («Unirme», §56): con
     * `--quickPlayMultiplayer` desde la 1.20, que es lo que hace el launcher
     * oficial, y con `--server` y `--port` en las de antes. La dirección va tal
     * cual: con el puerto escrito, el juego se saltaría el registro SRV.
     */
    public static String[] conEntrada(String[] argumentos, MinecraftProfile perfil, JMinecraftVersionList.Version version) {
        if (perfil == null || perfil.nyroxEntrar == null || perfil.nyroxEntrar.trim().isEmpty()) return argumentos;
        String destino = perfil.nyroxEntrar.trim();
        List<String> todos = new ArrayList<>(Arrays.asList(argumentos));
        boolean quickPlay = version != null && version.arguments != null && version.arguments.game != null
                && new Gson().toJson(version.arguments.game).contains("quickPlayMultiplayer");
        if (quickPlay) {
            todos.add("--quickPlayMultiplayer");
            todos.add(destino);
        } else {
            String host = destino;
            String puerto = "25565";
            int dos = destino.lastIndexOf(':');
            if (dos > 0 && destino.indexOf(':') == dos) {
                host = destino.substring(0, dos);
                puerto = destino.substring(dos + 1);
            }
            todos.add("--server");
            todos.add(host);
            todos.add("--port");
            todos.add(puerto);
        }
        return todos.toArray(new String[0]);
    }
}
