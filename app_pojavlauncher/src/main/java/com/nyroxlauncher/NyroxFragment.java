package com.nyroxlauncher;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.kdt.pojavlaunch.CustomControlsActivity;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.screens.LauncherPreferenceFragment;

/**
 * La pantalla de Nyrox en Android (ESTADO de LauncherMC, §74): la misma ventana
 * que en el ordenador, en un WebView, en vez del menú de Amethyst. La página
 * sale de los assets de la app (assets/nyrox, lo que hace `npm run movil:web`)
 * por https://appassets.androidplatform.net, que es lo que el WebView trata
 * como un sitio seguro sin serlo de verdad.
 */
public class NyroxFragment extends Fragment {
    public static final String TAG = "NyroxFragment";
    private static final String ORIGEN = "https://appassets.androidplatform.net";
    private static final String PAGINA = ORIGEN + "/nyrox/index.html";

    private static final Map<String, String> TIPOS = new HashMap<>();
    static {
        TIPOS.put("html", "text/html");
        TIPOS.put("js", "text/javascript");
        TIPOS.put("mjs", "text/javascript");
        TIPOS.put("css", "text/css");
        TIPOS.put("json", "application/json");
        TIPOS.put("png", "image/png");
        TIPOS.put("jpg", "image/jpeg");
        TIPOS.put("webp", "image/webp");
        TIPOS.put("svg", "image/svg+xml");
        TIPOS.put("woff2", "font/woff2");
        TIPOS.put("woff", "font/woff");
        TIPOS.put("wav", "audio/wav");
        TIPOS.put("mp3", "audio/mpeg");
        TIPOS.put("ogg", "audio/ogg");
    }

    private WebView web;
    private NyroxBridge puente;

    /** El pedido de la página que espera a que el usuario elija o guarde un fichero. */
    private String esperandoElegir;
    private String esperandoGuardar;
    private File porGuardar;

    private ActivityResultLauncher<String[]> elegirUno;
    private ActivityResultLauncher<String[]> elegirVarios;
    private ActivityResultLauncher<String> guardarComo;

    @Override
    public void onCreate(@Nullable Bundle guardado) {
        super.onCreate(guardado);
        elegirUno = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> elegidos(uri == null ? null : java.util.Collections.singletonList(uri)));
        elegirVarios = registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), this::elegidos);
        guardarComo = registerForActivityResult(new ActivityResultContracts.CreateDocument(), this::guardado);
        requireActivity().getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // Atrás en Nyrox es salir sin cerrar: tus amigos siguen viéndote mientras Android lo deje.
                requireActivity().moveTaskToBack(true);
            }
        });
    }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle guardado) {
        web = new WebView(requireContext());
        web.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.setBackgroundColor(0xFF0B0D16);
        WebSettings ajustes = web.getSettings();
        ajustes.setJavaScriptEnabled(true);
        ajustes.setDomStorageEnabled(true);
        // La página mide 1040 de ancho, como la ventana del ordenador, y el WebView
        // la encoge para que quepa (movil/servicios/zoom.ts).
        ajustes.setUseWideViewPort(true);
        ajustes.setLoadWithOverviewMode(true);
        ajustes.setSupportZoom(false);
        ajustes.setBuiltInZoomControls(false);
        ajustes.setMediaPlaybackRequiresUserGesture(false);
        ajustes.setAllowFileAccess(false);
        ajustes.setAllowContentAccess(false);
        ajustes.setTextZoom(100);

        puente = new NyroxBridge(this, web);
        web.addJavascriptInterface(puente, "NyroxNative");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView vista, WebResourceRequest pedido) {
                return deLaApp(pedido.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView vista, WebResourceRequest pedido) {
                Uri url = pedido.getUrl();
                if (url.toString().startsWith(ORIGEN + "/nyrox/")) return false;
                // Cualquier otra cosa se abre fuera, en el navegador.
                puente.abrirEnlace(url.toString());
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage mensaje) {
                Log.d("NyroxWeb", mensaje.message() + " (" + mensaje.sourceId() + ":" + mensaje.lineNumber() + ")");
                return true;
            }
        });
        WebView.setWebContentsDebuggingEnabled(Nyrox.DEPURAR);
        web.loadUrl(PAGINA);
        return web;
    }

    /** Lo de assets/nyrox, con su tipo: los módulos de JavaScript no cargan sin él. */
    private WebResourceResponse deLaApp(Uri url) {
        String texto = url.toString();
        if (!texto.startsWith(ORIGEN + "/nyrox/")) return null;
        String ruta = url.getPath();
        if (ruta == null || ruta.contains("..")) return null;
        String fichero = ruta.substring(1);
        String extension = fichero.contains(".") ? fichero.substring(fichero.lastIndexOf('.') + 1).toLowerCase() : "";
        String tipo = TIPOS.containsKey(extension) ? TIPOS.get(extension) : "application/octet-stream";
        try {
            InputStream entrada = requireContext().getAssets().open(fichero);
            WebResourceResponse respuesta = new WebResourceResponse(tipo, tipo.startsWith("text/") || tipo.endsWith("json") ? "utf-8" : null, entrada);
            Map<String, String> cabeceras = new HashMap<>();
            cabeceras.put("Cache-Control", "no-cache");
            respuesta.setResponseHeaders(cabeceras);
            return respuesta;
        } catch (Exception error) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "No está", null, null);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            NyroxJuego.alVolver(this, puente);
        }
    }

    @Override
    public void onPause() {
        // Sin pausar el WebView: la red de amigos sigue mientras se juega.
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (puente != null) puente.cerrar();
        if (web != null) {
            web.removeJavascriptInterface("NyroxNative");
            web.destroy();
            web = null;
        }
        super.onDestroyView();
    }

    /* ---------------------------------------------------- elegir y guardar */

    void elegir(String id, JSONObject pedido) {
        JSONArray tipos = pedido.optJSONArray("tipos");
        String[] mimes;
        if (tipos == null || tipos.length() == 0) mimes = new String[]{"*/*"};
        else {
            mimes = new String[tipos.length()];
            for (int i = 0; i < tipos.length(); i++) mimes[i] = tipos.optString(i, "*/*");
        }
        final String[] finales = mimes;
        boolean varios = pedido.optBoolean("varios", false);
        requireActivity().runOnUiThread(() -> {
            esperandoElegir = id;
            if (varios) elegirVarios.launch(finales);
            else elegirUno.launch(finales);
        });
    }

    /** Lo elegido se copia a /tmp/elegido/…, que es lo que lee el código del escritorio. */
    private void elegidos(@Nullable List<Uri> uris) {
        final String id = esperandoElegir;
        esperandoElegir = null;
        if (id == null) return;
        new Thread(() -> {
            try {
                JSONArray rutas = new JSONArray();
                if (uris != null) {
                    String carpeta = "/tmp/elegido/" + System.currentTimeMillis();
                    for (Uri uri : uris) {
                        String nombre = nombreDe(uri);
                        String virtual = carpeta + "/" + nombre;
                        File destino = puente.real(virtual);
                        File padre = destino.getParentFile();
                        if (padre != null) padre.mkdirs();
                        InputStream entrada = requireContext().getContentResolver().openInputStream(uri);
                        if (entrada == null) continue;
                        NyroxBridge.volcar(entrada, new FileOutputStream(destino));
                        rutas.put(virtual);
                    }
                }
                JSONObject resultado = new JSONObject();
                resultado.put("ok", true);
                resultado.put("rutas", rutas);
                puente.contestar(id, resultado);
            } catch (Throwable error) {
                puente.fallar(id, error);
            }
        }).start();
    }

    private String nombreDe(Uri uri) {
        String nombre = "fichero";
        try (Cursor cursor = requireContext().getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int columna = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (columna >= 0) nombre = cursor.getString(columna);
            }
        } catch (Throwable ignorado) {
            /* sin nombre: «fichero» */
        }
        return nombre.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    void guardar(String id, JSONObject pedido, File fichero) {
        String nombre = pedido.optString("nombre", fichero.getName());
        requireActivity().runOnUiThread(() -> {
            esperandoGuardar = id;
            porGuardar = fichero;
            guardarComo.launch(nombre);
        });
    }

    private void guardado(@Nullable Uri uri) {
        final String id = esperandoGuardar;
        final File fichero = porGuardar;
        esperandoGuardar = null;
        porGuardar = null;
        if (id == null) return;
        new Thread(() -> {
            try {
                if (uri != null && fichero != null) {
                    OutputStream salida = requireContext().getContentResolver().openOutputStream(uri);
                    if (salida != null) NyroxBridge.volcar(new FileInputStream(fichero), salida);
                }
                JSONObject resultado = new JSONObject();
                resultado.put("ok", true);
                resultado.put("guardado", uri != null);
                puente.contestar(id, resultado);
            } catch (Throwable error) {
                puente.fallar(id, error);
            }
        }).start();
    }

    /* ------------------------------------------------------- lo de Amethyst */

    void abrirAjustes() {
        Tools.swapFragment(requireActivity(), LauncherPreferenceFragment.class, "SETTINGS_FRAGMENT", null);
    }

    void abrirControles() {
        startActivity(new Intent(requireContext(), CustomControlsActivity.class));
    }

    void salir() {
        requireActivity().moveTaskToBack(true);
    }
}
