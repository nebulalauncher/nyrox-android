package com.nyroxlauncher;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import net.kdt.pojavlaunch.Tools;

/**
 * El puente entre la página de Nyrox y Android (ESTADO de LauncherMC, §74):
 * `window.NyroxNative`. Lo que tiene al otro lado está en
 * LauncherMC/movil/puente.ts, y la versión de mentira con la que se prueba en
 * el ordenador, en LauncherMC/scripts/test-app/movil-puente.cjs: los tres
 * tienen que decir lo mismo.
 *
 * Los ficheros contestan en el acto: los datos en base64, o «!CÓDIGO mensaje»
 * si falla, con los códigos de Node (ENOENT, EISDIR…). Lo que tarda se pide
 * con `pedir(id, especificación)` y se contesta luego en la página con
 * `window.__nyrox.contestar(id, resultado)`.
 *
 * Las rutas son de mentira, y no se sale de ellas:
 *   /datos/minecraft/… → la .minecraft de Amethyst (versiones, librerías, instancias)
 *   /datos/…           → files/nyrox, lo privado de Nyrox (cuentas, chats, ajustes)
 *   /tmp/…             → cache/nyrox
 */
public class NyroxBridge {
    private static final String TAG = "NyroxBridge";
    private static final String SELLO = "nyrox-sello";

    private final NyroxFragment fragment;
    private final WebView web;
    private final Context context;
    private final ExecutorService trabajos = Executors.newCachedThreadPool();
    private final Map<String, HttpURLConnection> enCurso = new ConcurrentHashMap<>();

    NyroxBridge(NyroxFragment fragment, WebView web) {
        this.fragment = fragment;
        this.web = web;
        this.context = web.getContext().getApplicationContext();
    }

    /* ------------------------------------------------------------- rutas */

    File real(String virtual) throws IOException {
        String limpio = virtual.replace('\\', '/');
        File base;
        String resto;
        if (limpio.equals("/datos/minecraft") || limpio.startsWith("/datos/minecraft/")) {
            base = new File(Tools.DIR_GAME_NEW);
            resto = limpio.substring("/datos/minecraft".length());
        } else if (limpio.equals("/datos") || limpio.startsWith("/datos/")) {
            base = new File(context.getFilesDir(), "nyrox");
            resto = limpio.substring("/datos".length());
        } else if (limpio.equals("/tmp") || limpio.startsWith("/tmp/")) {
            base = new File(context.getCacheDir(), "nyrox");
            resto = limpio.substring("/tmp".length());
        } else {
            throw new SecurityException("ruta fuera de la app: " + limpio);
        }
        File destino = new File(base, resto);
        String raiz = base.getCanonicalPath();
        String canonico = destino.getCanonicalPath();
        if (!canonico.equals(raiz) && !canonico.startsWith(raiz + File.separator)) {
            throw new SecurityException("ruta fuera de la app: " + limpio);
        }
        return destino;
    }

    private static String fallo(Throwable error) {
        String codigo = "EIO";
        if (error instanceof FileNotFoundException) codigo = "ENOENT";
        else if (error instanceof SecurityException) codigo = "EACCES";
        return "!" + codigo + " " + error.getMessage();
    }

    /* ----------------------------------------------------------- ficheros */

    @JavascriptInterface
    public String ficheroLeer(String ruta) {
        try {
            File fichero = real(ruta);
            if (!fichero.exists()) return "!ENOENT no existe " + ruta;
            if (fichero.isDirectory()) return "!EISDIR es una carpeta " + ruta;
            return Base64.encodeToString(leerTodo(new FileInputStream(fichero)), Base64.NO_WRAP);
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroTrozo(String ruta, double desde, double largo) {
        try {
            File fichero = real(ruta);
            if (!fichero.exists()) return "!ENOENT no existe " + ruta;
            try (RandomAccessFile acceso = new RandomAccessFile(fichero, "r")) {
                long inicio = (long) desde;
                long quedan = Math.max(0, acceso.length() - inicio);
                int cuantos = (int) Math.min(quedan, (long) largo);
                byte[] datos = new byte[cuantos];
                acceso.seek(inicio);
                acceso.readFully(datos);
                return Base64.encodeToString(datos, Base64.NO_WRAP);
            }
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroEscribir(String ruta, String base64, boolean anadir) {
        try {
            File fichero = real(ruta);
            File padre = fichero.getParentFile();
            if (padre != null && !padre.exists() && !padre.mkdirs()) return "!EIO no se pudo crear " + padre;
            try (FileOutputStream salida = new FileOutputStream(fichero, anadir)) {
                salida.write(Base64.decode(base64, Base64.DEFAULT));
            }
            return "";
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroInfo(String ruta) {
        try {
            File fichero = real(ruta);
            if (!fichero.exists()) return "!ENOENT no existe " + ruta;
            JSONObject info = new JSONObject();
            info.put("tipo", fichero.isDirectory() ? "carpeta" : "fichero");
            info.put("tamano", fichero.isDirectory() ? 0 : fichero.length());
            info.put("cambiado", fichero.lastModified());
            return info.toString();
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroListar(String ruta) {
        try {
            File carpeta = real(ruta);
            if (!carpeta.exists()) return "!ENOENT no existe " + ruta;
            if (!carpeta.isDirectory()) return "!ENOTDIR no es una carpeta " + ruta;
            JSONArray lista = new JSONArray();
            File[] dentro = carpeta.listFiles();
            if (dentro != null) {
                for (File item : dentro) {
                    JSONObject entrada = new JSONObject();
                    entrada.put("nombre", item.getName());
                    entrada.put("carpeta", item.isDirectory());
                    lista.put(entrada);
                }
            }
            return lista.toString();
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroCarpeta(String ruta) {
        try {
            File carpeta = real(ruta);
            if (carpeta.isDirectory()) return "";
            if (carpeta.exists()) return "!EEXIST ya existe un fichero " + ruta;
            return carpeta.mkdirs() || carpeta.isDirectory() ? "" : "!EIO no se pudo crear " + ruta;
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroMover(String de, String a) {
        try {
            File origen = real(de);
            File destino = real(a);
            if (!origen.exists()) return "!ENOENT no existe " + de;
            File padre = destino.getParentFile();
            if (padre != null) padre.mkdirs();
            // Como en Node: lo que hubiera en el destino se reemplaza.
            if (destino.exists() && destino.isFile()) destino.delete();
            if (origen.renameTo(destino)) return "";
            copiar(origen, destino);
            borrar(origen);
            return "";
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroBorrar(String ruta, boolean recursivo) {
        try {
            File fichero = real(ruta);
            if (!fichero.exists()) return "!ENOENT no existe " + ruta;
            if (fichero.isDirectory() && !recursivo) {
                String[] dentro = fichero.list();
                if (dentro != null && dentro.length > 0) return "!ENOTEMPTY la carpeta no está vacía " + ruta;
            }
            borrar(fichero);
            return "";
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String ficheroCopiar(String de, String a) {
        try {
            File origen = real(de);
            if (!origen.exists()) return "!ENOENT no existe " + de;
            File destino = real(a);
            File padre = destino.getParentFile();
            if (padre != null) padre.mkdirs();
            copiar(origen, destino);
            return "";
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    static byte[] leerTodo(InputStream entrada) throws IOException {
        try (InputStream dentro = entrada) {
            ByteArrayOutputStream salida = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            int leidos;
            while ((leidos = dentro.read(buffer)) > 0) salida.write(buffer, 0, leidos);
            return salida.toByteArray();
        }
    }

    static void volcar(InputStream entrada, OutputStream salida) throws IOException {
        try (InputStream dentro = entrada; OutputStream fuera = salida) {
            byte[] buffer = new byte[65536];
            int leidos;
            while ((leidos = dentro.read(buffer)) > 0) fuera.write(buffer, 0, leidos);
        }
    }

    private static void copiar(File origen, File destino) throws IOException {
        volcar(new FileInputStream(origen), new FileOutputStream(destino));
    }

    private static void borrar(File fichero) {
        if (fichero.isDirectory()) {
            File[] dentro = fichero.listFiles();
            if (dentro != null) for (File item : dentro) borrar(item);
        }
        fichero.delete();
    }

    /* ---------------------------------------------------------- lo que tarda */

    void contestar(String id, JSONObject resultado) {
        final String codigo = "window.__nyrox&&window.__nyrox.contestar(" + JSONObject.quote(id) + "," + JSONObject.quote(resultado.toString()) + ")";
        web.post(() -> web.evaluateJavascript(codigo, null));
    }

    void fallar(String id, Throwable error) {
        try {
            JSONObject resultado = new JSONObject();
            resultado.put("ok", false);
            resultado.put("error", error.getMessage() != null ? error.getMessage() : error.toString());
            contestar(id, resultado);
        } catch (JSONException ignorado) {
            /* no pasa */
        }
    }

    /** Avisa a la página de algo suyo: el progreso de una descarga, que el juego se ha cerrado… */
    void evento(String nombre, JSONObject datos) {
        final String codigo = "window.__nyrox&&window.__nyrox.evento(" + JSONObject.quote(nombre) + "," + JSONObject.quote(datos.toString()) + ")";
        web.post(() -> web.evaluateJavascript(codigo, null));
    }

    @JavascriptInterface
    public void pedir(final String id, final String especificacion) {
        trabajos.execute(() -> {
            try {
                JSONObject pedido = new JSONObject(especificacion);
                String tipo = pedido.optString("tipo");
                switch (tipo) {
                    case "http": http(id, pedido); break;
                    case "sondeo": sondeo(id, pedido); break;
                    case "elegir": fragment.elegir(id, pedido); break;
                    case "guardar": fragment.guardar(id, pedido, real(pedido.getString("ruta"))); break;
                    case "jugar": NyroxJuego.jugar(fragment, this, id, pedido); break;
                    case "instalar-loader": NyroxJuego.instalarLoader(fragment, this, id, pedido); break;
                    case "optifine": NyroxOptiFine.abrir(fragment, this, id, pedido); break;
                    default: throw new IOException("Android no sabe hacer «" + tipo + "»");
                }
            } catch (Throwable error) {
                Log.w(TAG, "pedir " + especificacion.substring(0, Math.min(80, especificacion.length())), error);
                fallar(id, error);
            }
        });
    }

    @JavascriptInterface
    public void cancelar(String id) {
        HttpURLConnection conexion = enCurso.remove(id);
        if (conexion != null) conexion.disconnect();
    }

    /** La red de la página: Microsoft, Xbox, Mojang y Modrinth no dejan pedirlo desde un WebView. */
    private void http(String id, JSONObject pedido) throws Exception {
        URL url = new URL(pedido.getString("url"));
        String protocolo = url.getProtocol();
        if (!"https".equals(protocolo) && !"http".equals(protocolo)) throw new IOException("Solo http y https");
        HttpURLConnection conexion = (HttpURLConnection) url.openConnection();
        enCurso.put(id, conexion);
        try {
            String metodo = pedido.optString("metodo", "GET");
            conexion.setRequestMethod(metodo);
            conexion.setInstanceFollowRedirects(true);
            conexion.setConnectTimeout(30_000);
            conexion.setReadTimeout(120_000);
            JSONObject cabeceras = pedido.optJSONObject("cabeceras");
            if (cabeceras != null) {
                Iterator<String> nombres = cabeceras.keys();
                while (nombres.hasNext()) {
                    String nombre = nombres.next();
                    // La compresión la hace HttpURLConnection sola, y la quita al leer.
                    if (nombre.equalsIgnoreCase("accept-encoding") || nombre.equalsIgnoreCase("content-length")) continue;
                    conexion.setRequestProperty(nombre, cabeceras.getString(nombre));
                }
            }
            String cuerpo = pedido.optString("cuerpo", "");
            if (!cuerpo.isEmpty()) {
                byte[] datos = Base64.decode(cuerpo, Base64.DEFAULT);
                conexion.setDoOutput(true);
                conexion.setFixedLengthStreamingMode(datos.length);
                try (OutputStream salida = conexion.getOutputStream()) {
                    salida.write(datos);
                }
            }

            int estado = conexion.getResponseCode();
            JSONObject resultado = new JSONObject();
            resultado.put("ok", true);
            resultado.put("estado", estado);
            resultado.put("texto", conexion.getResponseMessage() != null ? conexion.getResponseMessage() : "");
            resultado.put("url", conexion.getURL().toString());
            JSONObject vuelta = new JSONObject();
            for (Map.Entry<String, List<String>> cabecera : conexion.getHeaderFields().entrySet()) {
                if (cabecera.getKey() == null || cabecera.getValue() == null || cabecera.getValue().isEmpty()) continue;
                String nombre = cabecera.getKey().toLowerCase();
                if (nombre.equals("content-encoding") || nombre.equals("content-length") || nombre.startsWith("x-android")) continue;
                vuelta.put(nombre, cabecera.getValue().get(0));
            }
            resultado.put("cabeceras", vuelta);

            InputStream entrada = estado >= 400 ? conexion.getErrorStream() : conexion.getInputStream();
            long tope = pedido.optLong("enFichero", 512 * 1024);
            if (entrada == null) {
                resultado.put("cuerpo", "");
                resultado.put("tamano", 0);
            } else {
                // Lo pequeño, en la respuesta; lo grande, a un fichero que la página lee a trozos.
                ByteArrayOutputStream memoria = new ByteArrayOutputStream();
                byte[] buffer = new byte[65536];
                int leidos;
                long total = 0;
                OutputStream fichero = null;
                File destino = null;
                try (InputStream dentro = entrada) {
                    while ((leidos = dentro.read(buffer)) > 0) {
                        total += leidos;
                        if (fichero == null && total > tope) {
                            destino = real("/tmp/red/" + id);
                            File padre = destino.getParentFile();
                            if (padre != null) padre.mkdirs();
                            fichero = new FileOutputStream(destino);
                            memoria.writeTo(fichero);
                            memoria = null;
                        }
                        if (fichero != null) fichero.write(buffer, 0, leidos);
                        else memoria.write(buffer, 0, leidos);
                    }
                } finally {
                    if (fichero != null) fichero.close();
                }
                resultado.put("tamano", total);
                if (destino != null) resultado.put("fichero", "/tmp/red/" + id);
                else resultado.put("cuerpo", Base64.encodeToString(memoria.toByteArray(), Base64.NO_WRAP));
            }
            contestar(id, resultado);
        } finally {
            enCurso.remove(id);
            conexion.disconnect();
        }
    }

    /** El «Server List Ping» del juego: lo que enseña Multijugador de cada servidor. */
    private void sondeo(String id, JSONObject pedido) throws Exception {
        String host = pedido.getString("host");
        int puerto = pedido.optInt("puerto", 25565);
        int tiempo = pedido.optInt("tiempo", 6000);
        long empezo = System.currentTimeMillis();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, puerto), tiempo);
            socket.setSoTimeout(tiempo);
            DataOutputStream salida = new DataOutputStream(socket.getOutputStream());
            DataInputStream entrada = new DataInputStream(socket.getInputStream());

            ByteArrayOutputStream saludo = new ByteArrayOutputStream();
            DataOutputStream escritor = new DataOutputStream(saludo);
            escribirVarInt(escritor, 0x00);
            escribirVarInt(escritor, 767);
            byte[] nombre = host.getBytes(StandardCharsets.UTF_8);
            escribirVarInt(escritor, nombre.length);
            escritor.write(nombre);
            escritor.writeShort(puerto);
            escribirVarInt(escritor, 1);
            escribirVarInt(salida, saludo.size());
            salida.write(saludo.toByteArray());
            salida.writeByte(0x01);
            salida.writeByte(0x00);
            salida.flush();

            leerVarInt(entrada);
            int paquete = leerVarInt(entrada);
            if (paquete != 0x00) throw new IOException("El servidor contestó algo que no es su estado");
            int largo = leerVarInt(entrada);
            if (largo <= 0 || largo > 4 * 1024 * 1024) throw new IOException("Estado ilegible");
            byte[] json = new byte[largo];
            entrada.readFully(json);

            JSONObject resultado = new JSONObject();
            resultado.put("ok", true);
            resultado.put("estado", new String(json, StandardCharsets.UTF_8));
            resultado.put("ping", System.currentTimeMillis() - empezo);
            contestar(id, resultado);
        }
    }

    private static void escribirVarInt(DataOutputStream salida, int valor) throws IOException {
        while ((valor & ~0x7F) != 0) {
            salida.writeByte((valor & 0x7F) | 0x80);
            valor >>>= 7;
        }
        salida.writeByte(valor);
    }

    private static int leerVarInt(DataInputStream entrada) throws IOException {
        int valor = 0;
        for (int i = 0; i < 5; i++) {
            int b = entrada.readUnsignedByte();
            valor |= (b & 0x7F) << (7 * i);
            if ((b & 0x80) == 0) return valor;
        }
        throw new IOException("VarInt demasiado largo");
    }

    /* ------------------------------------------------------------ sellado */

    private SecretKey claveDeSello() throws Exception {
        KeyStore almacen = KeyStore.getInstance("AndroidKeyStore");
        almacen.load(null);
        KeyStore.Entry entrada = almacen.getEntry(SELLO, null);
        if (entrada instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) entrada).getSecretKey();
        KeyGenerator generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generador.init(new KeyGenParameterSpec.Builder(SELLO, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generador.generateKey();
    }

    /** «Recordar usuario»: la llave va sellada con una clave del Keystore, que no sale del teléfono. */
    @JavascriptInterface
    public String sellar(String texto) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return "!ENOSYS sin Keystore";
        try {
            Cipher cifrado = Cipher.getInstance("AES/GCM/NoPadding");
            cifrado.init(Cipher.ENCRYPT_MODE, claveDeSello());
            byte[] iv = cifrado.getIV();
            byte[] datos = cifrado.doFinal(texto.getBytes(StandardCharsets.UTF_8));
            byte[] junto = new byte[1 + iv.length + datos.length];
            junto[0] = (byte) iv.length;
            System.arraycopy(iv, 0, junto, 1, iv.length);
            System.arraycopy(datos, 0, junto, 1 + iv.length, datos.length);
            return Base64.encodeToString(junto, Base64.NO_WRAP);
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    @JavascriptInterface
    public String abrirSellado(String sellado) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return "!ENOSYS sin Keystore";
        try {
            byte[] junto = Base64.decode(sellado, Base64.DEFAULT);
            int largo = junto[0];
            Cipher cifrado = Cipher.getInstance("AES/GCM/NoPadding");
            cifrado.init(Cipher.DECRYPT_MODE, claveDeSello(), new GCMParameterSpec(128, junto, 1, largo));
            byte[] datos = cifrado.doFinal(junto, 1 + largo, junto.length - 1 - largo);
            return new String(datos, StandardCharsets.UTF_8);
        } catch (Throwable error) {
            return fallo(error);
        }
    }

    /* ------------------------------------------------------------ sistema */

    @JavascriptInterface
    public void abrirEnlace(String url) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://") || url.startsWith("mailto:"))) return;
        web.post(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Throwable error) {
                Log.w(TAG, "abrirEnlace", error);
            }
        });
    }

    @JavascriptInterface
    public void copiarTexto(String texto) {
        web.post(() -> {
            ClipboardManager portapapeles = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (portapapeles != null) portapapeles.setPrimaryClip(ClipData.newPlainText("Nyrox", texto));
        });
    }

    @JavascriptInterface
    public String dispositivo() {
        try {
            ActivityManager gestor = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo memoria = new ActivityManager.MemoryInfo();
            if (gestor != null) gestor.getMemoryInfo(memoria);
            DisplayMetrics medidas = context.getResources().getDisplayMetrics();
            JSONObject info = new JSONObject();
            info.put("version", Nyrox.VERSION);
            info.put("versionCodigo", Nyrox.VERSION_CODIGO);
            info.put("modelo", Build.MANUFACTURER + " " + Build.MODEL);
            info.put("android", Build.VERSION.RELEASE);
            info.put("memoriaMb", memoria.totalMem / (1024 * 1024));
            info.put("anchoDp", Math.round(Math.max(medidas.widthPixels, medidas.heightPixels) / medidas.density));
            info.put("altoDp", Math.round(Math.min(medidas.widthPixels, medidas.heightPixels) / medidas.density));
            return info.toString();
        } catch (JSONException error) {
            return "{}";
        }
    }

    @JavascriptInterface
    public String juegoVivo() {
        return NyroxJuego.procesoDelJuego(context) != null ? "1" : "0";
    }

    @JavascriptInterface
    public void cerrarJuego() {
        ActivityManager.RunningAppProcessInfo proceso = NyroxJuego.procesoDelJuego(context);
        if (proceso != null) android.os.Process.killProcess(proceso.pid);
    }

    @JavascriptInterface
    public void ajustesAndroid() {
        web.post(fragment::abrirAjustes);
    }

    @JavascriptInterface
    public void controles() {
        web.post(fragment::abrirControles);
    }

    @JavascriptInterface
    public void salir() {
        web.post(fragment::salir);
    }

    @JavascriptInterface
    public void avisar(String titulo, String texto) {
        /* Los avisos del chat con la app en segundo plano: en una versión siguiente. */
    }

    void cerrar() {
        trabajos.shutdownNow();
    }
}
