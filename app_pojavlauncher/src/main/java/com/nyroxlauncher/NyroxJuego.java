package com.nyroxlauncher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;

import net.kdt.pojavlaunch.JMinecraftVersionList;
import net.kdt.pojavlaunch.JavaGUILauncherActivity;
import net.kdt.pojavlaunch.MainActivity;
import net.kdt.pojavlaunch.PojavProfile;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.modloaders.ForgeUtils;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.progresskeeper.ProgressKeeper;
import net.kdt.pojavlaunch.progresskeeper.ProgressListener;
import net.kdt.pojavlaunch.tasks.AsyncMinecraftDownloader;
import net.kdt.pojavlaunch.tasks.MinecraftDownloader;
import net.kdt.pojavlaunch.value.MinecraftAccount;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import com.kdt.mcgui.ProgressLayout;

/**
 * Jugar desde Nyrox en Android (ESTADO de LauncherMC, §74). La página ya ha
 * preparado lo suyo —el perfil de Fabric o Quilt, la carpeta de la instancia, la
 * cuenta de Minecraft con su token— y aquí se le pasa a Amethyst como si se
 * hubiera elegido en su menú: un perfil de lanzamiento por instancia, la cuenta
 * escrita en su carpeta de cuentas, y su descargador, que baja lo que falte y
 * abre el juego en su actividad.
 */
final class NyroxJuego {
    private static final String TAG = "NyroxJuego";

    /** Si se lanzó una partida desde aquí, para avisar a la página cuando acabe. */
    private static volatile boolean lanzada = false;

    private NyroxJuego() {}

    @Nullable
    static ActivityManager.RunningAppProcessInfo procesoDelJuego(Context context) {
        ActivityManager gestor = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (gestor == null) return null;
        List<ActivityManager.RunningAppProcessInfo> procesos = gestor.getRunningAppProcesses();
        if (procesos == null) return null;
        for (ActivityManager.RunningAppProcessInfo proceso : procesos) {
            if (proceso.processName != null && proceso.processName.endsWith(":game")) return proceso;
        }
        return null;
    }

    /** Al volver a Nyrox: si el juego ya no está, se avisa a la página. */
    static void alVolver(NyroxFragment fragment, NyroxBridge puente) {
        if (!lanzada || procesoDelJuego(fragment.requireContext()) != null) return;
        lanzada = false;
        try {
            puente.evento("juego-cerrado", new JSONObject().put("codigo", 0));
        } catch (Exception ignorado) {
            /* no pasa */
        }
    }

    static void jugar(NyroxFragment fragment, NyroxBridge puente, String id, JSONObject pedido) throws Exception {
        final Activity actividad = fragment.requireActivity();
        String versionId = pedido.getString("version");
        File carpeta = puente.real(pedido.getString("carpeta"));
        if (!carpeta.exists() && !carpeta.mkdirs()) throw new IOException("No se pudo crear la carpeta de la instancia");

        // La cuenta, escrita como las de Amethyst. Sin token de refresco: lo renueva Nyrox antes de jugar.
        JSONObject cuenta = pedido.getJSONObject("cuenta");
        MinecraftAccount cuentaJuego = new MinecraftAccount();
        cuentaJuego.username = cuenta.getString("nombre");
        cuentaJuego.profileId = cuenta.getString("uuid");
        cuentaJuego.accessToken = cuenta.getString("token");
        cuentaJuego.isMicrosoft = true;
        cuentaJuego.msaRefreshToken = "0";
        cuentaJuego.xuid = "0";
        cuentaJuego.expiresAt = cuenta.optLong("caduca", System.currentTimeMillis() + 12 * 3600_000L);
        cuentaJuego.save();
        PojavProfile.setCurrentProfile(actividad, cuentaJuego.username);

        // El perfil de lanzamiento de esta instancia.
        LauncherProfiles.load();
        // Amethyst renombra con un UUID al azar todo perfil cuya clave no sea un UUID:
        // uno fijo, sacado de la instancia, para que siga siendo el mismo.
        String clave = java.util.UUID.nameUUIDFromBytes(("nyrox:" + pedido.getString("instancia")).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        MinecraftProfile perfil = LauncherProfiles.mainProfileJson.profiles.get(clave);
        if (perfil == null) perfil = new MinecraftProfile();
        perfil.name = "Nyrox · " + pedido.optString("nombre", "Instancia");
        perfil.lastVersionId = versionId;
        String casa = new File(Tools.DIR_GAME_HOME).getCanonicalPath();
        String dentro = carpeta.getCanonicalPath();
        perfil.gameDir = dentro.startsWith(casa + File.separator)
                ? Tools.LAUNCHERPROFILES_RTPREFIX + dentro.substring(casa.length() + 1)
                : dentro;
        String entrar = pedido.optString("entrar", "");
        perfil.nyroxEntrar = entrar.isEmpty() || "null".equals(entrar) ? null : entrar;
        LauncherProfiles.mainProfileJson.profiles.put(clave, perfil);
        LauncherProfiles.write();
        LauncherPreferences.DEFAULT_PREF.edit().putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, clave).commit();

        // El progreso de Amethyst, también en la barra de Nyrox.
        final ProgressListener oyente = new ProgressListener() {
            @Override public void onProgressStarted() {}
            @Override public void onProgressUpdated(int progreso, int recurso, Object... argumentos) {
                try {
                    String etapa = recurso != 0 ? actividad.getString(recurso, argumentos) : "Preparando Minecraft";
                    puente.evento("progreso", new JSONObject().put("etapa", etapa).put("fraccion", progreso / 100.0));
                } catch (Exception ignorado) {
                    /* un texto que no casa con sus argumentos */
                }
            }
            @Override public void onProgressEnded() {}
        };
        ProgressKeeper.addListener(ProgressLayout.DOWNLOAD_MINECRAFT, oyente);

        String normalizada = AsyncMinecraftDownloader.normalizeVersionId(versionId);
        // La lista de versiones de Mojang la carga Amethyst al abrir; si se pulsa Jugar
        // antes, se espera un poco. Una versión de Fabric o de Forge no está en ella, y no hace falta.
        JMinecraftVersionList.Version encontrada = AsyncMinecraftDownloader.getListedVersion(normalizada);
        for (int i = 0; encontrada == null && i < 30 && !new File(Tools.DIR_HOME_VERSION, normalizada + "/" + normalizada + ".json").exists()
                && net.kdt.pojavlaunch.extra.ExtraCore.getValue(net.kdt.pojavlaunch.extra.ExtraConstants.RELEASE_TABLE) == null; i++) {
            Thread.sleep(500);
            encontrada = AsyncMinecraftDownloader.getListedVersion(normalizada);
        }
        final JMinecraftVersionList.Version listada = encontrada;
        actividad.runOnUiThread(() -> new MinecraftDownloader().start(actividad, listada, normalizada, new AsyncMinecraftDownloader.DoneListener() {
            @Override
            public void onDownloadDone() {
                ProgressKeeper.removeListener(ProgressLayout.DOWNLOAD_MINECRAFT, oyente);
                ProgressKeeper.waitUntilDone(() -> actividad.runOnUiThread(() -> abrir(actividad, puente, id, normalizada)));
            }

            @Override
            public void onDownloadFailed(Throwable error) {
                ProgressKeeper.removeListener(ProgressLayout.DOWNLOAD_MINECRAFT, oyente);
                Log.w(TAG, "descarga", error);
                puente.fallar(id, new IOException("No se pudo bajar Minecraft: " + error.getMessage(), error));
            }
        }));
    }

    /**
     * Abre el juego. Amethyst cierra el launcher en este momento para dejarle
     * toda la memoria al juego; Nyrox solo lo hace en móviles justos de memoria:
     * con el launcher abierto, tus amigos te ven jugando y te llegan los mensajes.
     */
    private static void abrir(Activity actividad, NyroxBridge puente, String id, String version) {
        try {
            Intent intent = new Intent(actividad, MainActivity.class);
            intent.putExtra(MainActivity.INTENT_MINECRAFT_VERSION, version);
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            actividad.startActivity(intent);
            lanzada = true;
            puente.contestar(id, new JSONObject().put("ok", true).put("lanzado", true));
            if (!Nyrox.mantenerLauncher(actividad)) {
                actividad.getWindow().getDecorView().postDelayed(() -> {
                    actividad.finish();
                    android.os.Process.killProcess(android.os.Process.myPid());
                }, 1500);
            }
        } catch (Throwable error) {
            puente.fallar(id, error);
        }
    }

    /**
     * Forge y NeoForge: se baja el instalador y se abre en la actividad de
     * instaladores de Amethyst, que lo instala sin preguntar. La página espera a
     * que aparezca la versión en versions/.
     */
    static void instalarLoader(NyroxFragment fragment, NyroxBridge puente, String id, JSONObject pedido) throws Exception {
        String loader = pedido.getString("loader");
        String mc = pedido.getString("mcVersion");
        String build = pedido.getString("build");
        String url;
        File destino;
        if ("forge".equals(loader)) {
            String completa = build.startsWith(mc + "-") ? build : mc + "-" + build;
            url = ForgeUtils.getInstallerUrl(completa);
            destino = new File(Tools.DIR_CACHE, "nyrox-forge-installer.jar");
        } else if ("neoforge".equals(loader)) {
            url = "https://maven.neoforged.net/releases/net/neoforged/neoforge/" + build + "/neoforge-" + build + "-installer.jar";
            destino = new File(Tools.DIR_CACHE, "nyrox-neoforge-installer.jar");
        } else {
            throw new IOException("Ese loader no se instala así: " + loader);
        }

        HttpURLConnection conexion = (HttpURLConnection) new URL(url).openConnection();
        conexion.setConnectTimeout(30_000);
        conexion.setReadTimeout(120_000);
        if (conexion.getResponseCode() != 200) throw new IOException("No existe ese instalador (" + conexion.getResponseCode() + ")");
        try (InputStream entrada = conexion.getInputStream()) {
            NyroxBridge.volcar(entrada, new FileOutputStream(destino));
        } finally {
            conexion.disconnect();
        }

        Activity actividad = fragment.requireActivity();
        Intent intent = new Intent(actividad, JavaGUILauncherActivity.class);
        if ("forge".equals(loader)) ForgeUtils.addAutoInstallArgs(intent, destino, false);
        else intent.putExtra("javaArgs", "-jar " + destino.getAbsolutePath() + " --install-client").putExtra("openLogOutput", true);
        actividad.runOnUiThread(() -> actividad.startActivity(intent));
        puente.contestar(id, new JSONObject().put("ok", true));
    }
}
