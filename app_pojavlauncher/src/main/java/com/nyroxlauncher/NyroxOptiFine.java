package com.nyroxlauncher;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.net.Uri;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * OptiFine desde su página (ESTADO de LauncherMC, §78). Nadie más que su autor
 * puede repartirlo, así que no se baja de ningún espejo ni se salta su página
 * de descarga, que es de lo que vive —el instalador de Amethyst sí se la
 * salta—: se abre esa página, la de «(Mirror)» con sus anuncios, a pantalla
 * completa encima de Nyrox. Al pulsar «Download», el fichero no va a
 * Descargas: se baja aquí, a la ruta que dice la página de Nyrox, y ella lo
 * mira y lo pone en mods (movil/servicios/optifine.ts).
 *
 * Solo se acepta la descarga de ese fichero y de optifine.net; lo demás que se
 * intente bajar desde ahí —un anuncio— no se baja. La página no tiene el
 * puente de Nyrox ni acceso a ficheros.
 */
final class NyroxOptiFine {
    private static final String TAG = "NyroxOptiFine";
    private static final long TOPE = 64L * 1024 * 1024;
    private static final AtomicBoolean abierta = new AtomicBoolean(false);

    private final Activity actividad;
    private final NyroxBridge puente;
    private final String id;
    private final String pagina;
    private final String fichero;
    private final File destino;
    private final String titulo;

    private final AtomicBoolean contestado = new AtomicBoolean(false);
    private final AtomicBoolean bajando = new AtomicBoolean(false);
    private volatile boolean cerrada = false;
    private volatile String agente = null;

    private Dialog dialogo;
    private WebView web;
    private TextView estado;
    private ProgressBar barra;

    private NyroxOptiFine(Activity actividad, NyroxBridge puente, String id, String pagina, String fichero, File destino, String titulo) {
        this.actividad = actividad;
        this.puente = puente;
        this.id = id;
        this.pagina = pagina;
        this.fichero = fichero;
        this.destino = destino;
        this.titulo = titulo;
    }

    /** `{tipo: 'optifine', url, fichero, ruta, titulo}`: contesta `{ok}` con lo bajado en `ruta`, o `{ok, cancelado}`. */
    static void abrir(NyroxFragment fragment, NyroxBridge puente, String id, JSONObject pedido) throws Exception {
        String url = pedido.getString("url");
        String fichero = pedido.getString("fichero");
        File destino = puente.real(pedido.getString("ruta"));
        String titulo = pedido.optString("titulo", "OptiFine");
        Uri direccion = Uri.parse(url);
        if (!"https".equals(direccion.getScheme()) || !deOptiFine(direccion) || !"/adloadx".equals(direccion.getPath())) {
            throw new IOException("Esa no es la página de OptiFine");
        }
        if (!fichero.matches("(preview_)?OptiFine_[0-9A-Za-z._-]+\\.jar")) throw new IOException("Ese no es un fichero de OptiFine");
        if (!abierta.compareAndSet(false, true)) throw new IOException("La página de OptiFine ya está abierta");
        Activity actividad = fragment.requireActivity();
        actividad.runOnUiThread(() -> {
            try {
                new NyroxOptiFine(actividad, puente, id, url, fichero, destino, titulo).mostrar();
            } catch (Throwable error) {
                abierta.set(false);
                puente.fallar(id, error);
            }
        });
    }

    private static boolean deOptiFine(Uri direccion) {
        String host = direccion.getHost();
        return host != null && (host.equalsIgnoreCase("optifine.net") || host.equalsIgnoreCase("www.optifine.net"));
    }

    /** El enlace «Download» de su página: `downloadx?f=<fichero>&x=<clave>`. */
    private boolean esLaDescarga(Uri direccion) {
        String esquema = direccion.getScheme();
        return ("https".equalsIgnoreCase(esquema) || "http".equalsIgnoreCase(esquema))
                && deOptiFine(direccion)
                && "/downloadx".equals(direccion.getPath())
                && fichero.equals(direccion.getQueryParameter("f"));
    }

    private int dp(int valor) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, valor, actividad.getResources().getDisplayMetrics()));
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void mostrar() {
        LinearLayout raiz = new LinearLayout(actividad);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(0xFF0B0D16);

        LinearLayout arriba = new LinearLayout(actividad);
        arriba.setOrientation(LinearLayout.HORIZONTAL);
        arriba.setGravity(Gravity.CENTER_VERTICAL);
        arriba.setPadding(dp(16), dp(12), dp(8), dp(12));

        LinearLayout textos = new LinearLayout(actividad);
        textos.setOrientation(LinearLayout.VERTICAL);
        TextView nombre = new TextView(actividad);
        nombre.setText(titulo);
        nombre.setTextColor(0xFFFFFFFF);
        nombre.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        nombre.setTypeface(Typeface.DEFAULT_BOLD);
        estado = new TextView(actividad);
        estado.setText("Pulsa «Download» y Nyrox lo pone en su sitio. Puede salir un anuncio: es de lo que vive su autor.");
        estado.setTextColor(0xFFB4BCD6);
        estado.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        textos.addView(nombre);
        textos.addView(estado);
        arriba.addView(textos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button cerrar = new Button(actividad);
        cerrar.setText("Cerrar");
        cerrar.setAllCaps(false);
        cerrar.setTextColor(0xFFFFFFFF);
        cerrar.setBackgroundColor(0x00000000);
        cerrar.setOnClickListener(vista -> dialogo.cancel());
        arriba.addView(cerrar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        raiz.addView(arriba, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        barra = new ProgressBar(actividad, null, android.R.attr.progressBarStyleHorizontal);
        barra.setMax(100);
        barra.setVisibility(View.GONE);
        raiz.addView(barra, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)));

        web = new WebView(actividad);
        WebSettings ajustes = web.getSettings();
        ajustes.setJavaScriptEnabled(true);
        ajustes.setDomStorageEnabled(true);
        ajustes.setAllowFileAccess(false);
        ajustes.setAllowContentAccess(false);
        ajustes.setSupportMultipleWindows(false);
        ajustes.setJavaScriptCanOpenWindowsAutomatically(false);
        ajustes.setUseWideViewPort(true);
        ajustes.setLoadWithOverviewMode(true);
        ajustes.setBuiltInZoomControls(true);
        ajustes.setDisplayZoomControls(false);
        agente = ajustes.getUserAgentString();
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView vista, WebResourceRequest pedido) {
                Uri direccion = pedido.getUrl();
                if (esLaDescarga(direccion)) {
                    bajar(direccion.toString(), vista.getUrl());
                    return true;
                }
                // Los anuncios son páginas: se dejan. Un `intent:` o un `market:`, no.
                String esquema = direccion.getScheme();
                return !("https".equalsIgnoreCase(esquema) || "http".equalsIgnoreCase(esquema));
            }
        });
        // Por si el enlace llega por otro camino que no pase por arriba: la descarga en sí.
        web.setDownloadListener((url, agenteWeb, disposicion, tipo, largo) -> {
            Uri direccion = Uri.parse(url);
            if (esLaDescarga(direccion)) bajar(url, pagina);
        });
        raiz.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialogo = new Dialog(actividad, android.R.style.Theme_DeviceDefault_NoActionBar);
        dialogo.setContentView(raiz);
        dialogo.setCancelable(true);
        dialogo.setOnKeyListener((d, tecla, evento) -> {
            // Atrás vuelve en la página (de un anuncio a la de OptiFine) antes de cerrar.
            if (tecla == KeyEvent.KEYCODE_BACK && evento.getAction() == KeyEvent.ACTION_UP && web != null && web.canGoBack()) {
                web.goBack();
                return true;
            }
            return false;
        });
        dialogo.setOnCancelListener(d -> responder(false));
        dialogo.setOnDismissListener(d -> limpiar());
        dialogo.show();
        web.loadUrl(pagina);
    }

    private void enPantalla(Runnable cosa) {
        actividad.runOnUiThread(() -> {
            if (!cerrada) cosa.run();
        });
    }

    private void bajar(String enlace, String desde) {
        if (!bajando.compareAndSet(false, true)) return;
        enPantalla(() -> {
            estado.setText("Bajando " + fichero + "…");
            barra.setIndeterminate(true);
            barra.setVisibility(View.VISIBLE);
        });
        new Thread(() -> {
            File parcial = new File(destino.getPath() + ".parte");
            HttpURLConnection conexion = null;
            try {
                File padre = destino.getParentFile();
                if (padre != null && !padre.exists() && !padre.mkdirs()) throw new IOException("No se pudo crear la carpeta");
                conexion = (HttpURLConnection) new URL(enlace).openConnection();
                conexion.setConnectTimeout(30_000);
                conexion.setReadTimeout(60_000);
                conexion.setInstanceFollowRedirects(true);
                if (agente != null) conexion.setRequestProperty("User-Agent", agente);
                String galletas = CookieManager.getInstance().getCookie(enlace);
                if (galletas != null) conexion.setRequestProperty("Cookie", galletas);
                if (desde != null) conexion.setRequestProperty("Referer", desde);
                int codigo = conexion.getResponseCode();
                if (codigo != 200) throw new IOException("optifine.net contestó " + codigo);
                if (!deOptiFine(Uri.parse(conexion.getURL().toString()))) throw new IOException("La descarga no venía de optifine.net");
                long total = conexion.getContentLengthLong();
                if (total > TOPE) throw new IOException("Demasiado grande para ser OptiFine");
                try (InputStream entrada = conexion.getInputStream(); OutputStream salida = new FileOutputStream(parcial)) {
                    byte[] trozo = new byte[64 * 1024];
                    long llevado = 0;
                    int ultimo = -1;
                    int leido;
                    while ((leido = entrada.read(trozo)) != -1) {
                        if (cerrada) throw new InterruptedIOException("cerrada");
                        salida.write(trozo, 0, leido);
                        llevado += leido;
                        if (llevado > TOPE) throw new IOException("Demasiado grande para ser OptiFine");
                        if (total > 0) {
                            final int ahora = (int) (llevado * 100 / total);
                            if (ahora != ultimo) {
                                ultimo = ahora;
                                enPantalla(() -> {
                                    barra.setIndeterminate(false);
                                    barra.setProgress(ahora);
                                });
                            }
                        }
                    }
                }
                try (InputStream mira = new FileInputStream(parcial)) {
                    if (mira.read() != 'P' || mira.read() != 'K') throw new IOException("Lo que se bajó no es un .jar");
                }
                if (destino.exists() && !destino.delete()) throw new IOException("No se pudo guardar");
                if (!parcial.renameTo(destino)) throw new IOException("No se pudo guardar");
                responder(true);
                enPantalla(() -> dialogo.dismiss());
            } catch (Throwable error) {
                //noinspection ResultOfMethodCallIgnored
                parcial.delete();
                bajando.set(false);
                if (cerrada) return;
                Log.w(TAG, "bajar", error);
                final String porque = error.getMessage() != null ? error.getMessage() : error.toString();
                enPantalla(() -> {
                    barra.setVisibility(View.GONE);
                    estado.setText("No se pudo bajar (" + porque + "). Vuelve a pulsar «Download».");
                });
            } finally {
                if (conexion != null) conexion.disconnect();
            }
        }, "nyrox-optifine").start();
    }

    private void responder(boolean bajado) {
        if (!contestado.compareAndSet(false, true)) return;
        try {
            JSONObject resultado = new JSONObject().put("ok", true);
            if (!bajado) resultado.put("cancelado", true);
            puente.contestar(id, resultado);
        } catch (Exception ignorado) {
            /* no pasa */
        }
    }

    private void limpiar() {
        cerrada = true;
        responder(false);
        abierta.set(false);
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
    }
}
