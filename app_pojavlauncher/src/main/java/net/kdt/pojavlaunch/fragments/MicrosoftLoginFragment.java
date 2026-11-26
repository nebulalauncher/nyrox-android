package net.kdt.pojavlaunch.fragments;

import static net.kdt.pojavlaunch.PojavApplication.sExecutorService;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.nyroxlauncher.Nyrox;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.extra.ExtraConstants;
import net.kdt.pojavlaunch.extra.ExtraCore;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Nyrox: entrar con Microsoft con el código de dispositivo (ESTADO de LauncherMC, §73).
 *
 * Amethyst abría aquí una web con el identificador del launcher oficial de
 * Minecraft. Nyrox entra con el suyo, el que aprobó Mojang, como el launcher de
 * escritorio: se pide un código, la persona lo escribe en microsoft.com/link —
 * en el móvil o en otro aparato— y aquí se espera a que lo confirme. No hace
 * falta ninguna web dentro de la app ni registrar direcciones de vuelta en Azure.
 *
 * Al acabar no se guarda nada aquí: la llave de renovar va al
 * MicrosoftBackgroundLogin de siempre, que hace Xbox y Minecraft y crea la cuenta.
 */
public class MicrosoftLoginFragment extends Fragment {
    public static final String TAG = "MICROSOFT_LOGIN_FRAGMENT";
    private static final String DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code";

    private volatile boolean mCancelled;
    private TextView mCode;
    private TextView mStatus;
    private ProgressBar mProgress;
    private Button mOpen;
    private String mUserCode;
    private String mVerificationUri = "https://microsoft.com/link";

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_nyrox_device_login, container, false);
        mCode = view.findViewById(R.id.nyrox_login_code);
        mStatus = view.findViewById(R.id.nyrox_login_status);
        mProgress = view.findViewById(R.id.nyrox_login_progress);
        mOpen = view.findViewById(R.id.nyrox_login_open);
        mOpen.setOnClickListener(v -> copyAndOpen());
        mCancelled = false;
        requestCode();
        return view;
    }

    @Override
    public void onDestroyView() {
        // Si se sale de la pantalla, se deja de esperar a Microsoft.
        mCancelled = true;
        super.onDestroyView();
    }

    /* Lo que LauncherActivity le pregunta al pulsar atrás: aquí no hay web por la que volver. */
    public boolean canGoBack() { return false; }
    public void goBack() {}

    private void copyAndOpen() {
        Context context = getContext();
        if (context == null || mUserCode == null) return;
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Nyrox", mUserCode));
        Toast.makeText(context, R.string.nyrox_login_copied, Toast.LENGTH_SHORT).show();
        Tools.openURL(requireActivity(), mVerificationUri);
    }

    private void requestCode() {
        sExecutorService.execute(() -> {
            try {
                JSONObject code = post(Nyrox.OAUTH + "/devicecode",
                        "client_id", Nyrox.CLIENT_ID,
                        "scope", Nyrox.SCOPE);
                if (!code.has("device_code")) throw new IllegalStateException(code.optString("error_description", code.toString()));
                String deviceCode = code.getString("device_code");
                mUserCode = code.getString("user_code");
                mVerificationUri = code.optString("verification_uri", mVerificationUri);
                long interval = Math.max(1, code.optInt("interval", 5)) * 1000L;
                long deadline = System.currentTimeMillis() + code.optInt("expires_in", 900) * 1000L;

                Tools.runOnUiThread(() -> {
                    if (mCancelled) return;
                    mCode.setText(mUserCode);
                    mOpen.setEnabled(true);
                    mStatus.setText(getString(R.string.nyrox_login_waiting, mVerificationUri));
                });

                while (!mCancelled && System.currentTimeMillis() < deadline) {
                    Thread.sleep(interval);
                    if (mCancelled) return;
                    JSONObject reply = post(Nyrox.OAUTH + "/token",
                            "grant_type", DEVICE_GRANT,
                            "client_id", Nyrox.CLIENT_ID,
                            "device_code", deviceCode);
                    if (reply.has("refresh_token")) {
                        finish(reply.getString("refresh_token"));
                        return;
                    }
                    String error = reply.optString("error");
                    if ("authorization_pending".equals(error)) continue;
                    if ("slow_down".equals(error)) { interval += 5000; continue; }
                    // Rechazado, caducado o cualquier otra cosa: se dice y se para.
                    fail(text("authorization_declined".equals(error) ? R.string.nyrox_login_declined : R.string.nyrox_login_failed));
                    return;
                }
                if (!mCancelled) fail(text(R.string.nyrox_login_expired));
            } catch (InterruptedException ignored) {
                // Se salió de la pantalla.
            } catch (Exception e) {
                Log.e("NyroxLogin", "No se pudo entrar con Microsoft", e);
                fail(text(R.string.nyrox_login_failed));
            }
        });
    }

    private void finish(String refreshToken) {
        Tools.runOnUiThread(() -> {
            FragmentActivity activity = getActivity();
            if (mCancelled || activity == null) return;
            ExtraCore.setValue(ExtraConstants.MICROSOFT_LOGIN_TODO,
                    Uri.parse("nyrox-device://done?refresh=" + encode(refreshToken)));
            Toast.makeText(activity, R.string.nyrox_login_done, Toast.LENGTH_SHORT).show();
            Tools.backToMainMenu(activity);
        });
    }

    private void fail(String message) {
        Tools.runOnUiThread(() -> {
            if (mCancelled || mStatus == null) return;
            mProgress.setVisibility(View.GONE);
            mStatus.setText(message);
        });
    }

    /** getString sin que se caiga si la pantalla ya no está. */
    private String text(int id) {
        Context context = getContext();
        return context == null ? "" : context.getString(id);
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    /** Un POST de formulario; devuelve el JSON aunque sea un error (el 400 de «todavía no»). */
    private static JSONObject post(String address, String... pairs) throws Exception {
        StringBuilder form = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (form.length() > 0) form.append('&');
            form.append(encode(pairs[i])).append('=').append(encode(pairs[i + 1]));
        }
        byte[] body = form.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(address).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("Accept", "application/json");
        conn.setDoOutput(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body);
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String text = stream == null ? "{}" : Tools.read(stream);
        conn.disconnect();
        return new JSONObject(text);
    }
}
