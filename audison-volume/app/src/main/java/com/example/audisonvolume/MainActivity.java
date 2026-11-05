package com.example.audisonvolume;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int VID = 0x04D8;
    private static final int PID = 0xF56B;
    private static final String ACAO = "com.example.audisonvolume.USB_PERMISSAO";
    private static final int ORANGE = 0xFFFF7A1A;
    private static final int RED = 0xFFE5322D;
    private static final int TEXT = 0xFFF2F2F2;
    private static final int MUTED = 0xFF9A9A9A;

    private UsbManager usb;
    private UsbDeviceConnection conn;
    private UsbInterface intf;
    private UsbEndpoint epOut;

    private TextView status, dbText, logView;
    private SeekBar bar;
    private CheckBox auto;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        usb = (UsbManager) getSystemService(USB_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF121212);
        root.setPadding(dp(20), dp(40), dp(20), dp(20));

        TextView title = text("Audison AP5.9 - Volume (teste)", 20, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        root.addView(text("Deixe o volume do carro baixo e os tweeters desconectados nos primeiros testes.", 14, RED));

        Button conectar = botao("Conectar ao DSP");
        conectar.setOnClickListener(v -> tentarConectar(true));
        root.addView(conectar);

        status = text("Não conectado.", 14, MUTED);
        root.addView(status);

        dbText = text("-30.0 dB", 44, RED);
        dbText.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(dbText);

        bar = new SeekBar(this);
        bar.setMax(120);
        bar.setProgress(60);
        bar.setProgressTintList(ColorStateList.valueOf(RED));
        bar.setThumbTintList(ColorStateList.valueOf(RED));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                dbText.setText(String.format(Locale.US, "%.1f dB", dbDe(p)));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) {
                if (auto.isChecked()) enviarVolume();
            }
        });
        root.addView(bar);

        auto = new CheckBox(this);
        auto.setText("Enviar ao soltar o controle");
        auto.setTextColor(TEXT);
        auto.setChecked(true);
        auto.setButtonTintList(ColorStateList.valueOf(ORANGE));
        root.addView(auto);

        Button enviar = botao("Enviar volume");
        enviar.setOnClickListener(v -> enviarVolume());
        root.addView(enviar);

        logView = text("", 12, MUTED);
        logView.setTypeface(Typeface.MONOSPACE);
        ScrollView sv = new ScrollView(this);
        sv.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(12);
        root.addView(sv, lp);

        setContentView(root);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && conn == null) tentarConectar(false);
    }

    @Override
    protected void onDestroy() {
        desconectar();
        io.shutdown();
        super.onDestroy();
    }

    private void tentarConectar(boolean pedirPermissao) {
        if (conn != null) return;
        UsbDevice dev = null;
        for (UsbDevice d : usb.getDeviceList().values()) {
            if (d.getVendorId() == VID && d.getProductId() == PID) { dev = d; break; }
        }
        if (dev == null) {
            if (pedirPermissao) {
                status.setText("Aparelho não encontrado. Confira o cabo OTG e se o DSP está ligado.");
            }
            return;
        }
        if (!usb.hasPermission(dev)) {
            if (pedirPermissao) {
                Intent i = new Intent(ACAO).setPackage(getPackageName());
                int f = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) f |= PendingIntent.FLAG_MUTABLE;
                PendingIntent pi = PendingIntent.getBroadcast(this, 0, i, f);
                status.setText("Aguardando a sua permissão para usar o USB...");
                usb.requestPermission(dev, pi);
            }
            return;
        }
        UsbDeviceConnection c = usb.openDevice(dev);
        if (c == null) {
            status.setText("Não consegui abrir o aparelho.");
            return;
        }
        if (dev.getInterfaceCount() < 1) {
            c.close();
            status.setText("O aparelho não tem interface USB.");
            return;
        }
        UsbInterface in = dev.getInterface(0);
        UsbEndpoint out = null;
        for (int k = 0; k < in.getEndpointCount(); k++) {
            UsbEndpoint e = in.getEndpoint(k);
            if (e.getDirection() == UsbConstants.USB_DIR_OUT
                    && e.getType() == UsbConstants.USB_ENDPOINT_XFER_INT) {
                out = e;
            }
        }
        if (out == null || !c.claimInterface(in, true)) {
            c.close();
            status.setText("Não encontrei o canal de envio do aparelho.");
            return;
        }
        conn = c;
        intf = in;
        epOut = out;
        status.setText("Conectado: " + String.format(Locale.US, "%04X:%04X", VID, PID)
                + "  endpoint 0x" + Integer.toHexString(out.getAddress()));
        log("Conectado.");
    }

    private void desconectar() {
        if (conn != null) {
            try { conn.releaseInterface(intf); } catch (Exception ignorado) { }
            conn.close();
            conn = null;
        }
        status.setText("Não conectado.");
    }

    private void enviarVolume() {
        if (conn == null) {
            status.setText("Conecte ao DSP primeiro.");
            return;
        }
        final byte[] p = pacoteVolume(dbDe(bar.getProgress()));
        final UsbDeviceConnection c = conn;
        final UsbEndpoint e = epOut;
        io.execute(() -> {
            final int r = c.bulkTransfer(e, p, p.length, 1000);
            ui.post(() -> {
                if (r >= 0) {
                    log("ENVIADO " + hex(p, 8) + " ...");
                } else {
                    log("FALHA ao enviar (codigo " + r + "). Toque em Conectar de novo.");
                    desconectar();
                }
            });
        });
    }

    private static double dbDe(int progresso) {
        return -60.0 + progresso * 0.5;
    }

    private static byte[] pacoteVolume(double db) {
        byte[] p = new byte[64];
        Arrays.fill(p, (byte) 0xFF);
        p[0] = 0x50;
        p[1] = 0x00;
        int bits = Float.floatToIntBits((float) Math.pow(10.0, db / 20.0));
        p[2] = (byte) (bits >>> 24);
        p[3] = (byte) (bits >>> 16);
        p[4] = (byte) (bits >>> 8);
        p[5] = (byte) bits;
        return p;
    }

    private static String hex(byte[] a, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n && i < a.length; i++) {
            s.append(String.format("%02x ", a[i] & 0xFF));
        }
        return s.toString().trim();
    }

    private void log(String linha) {
        logView.setText(linha + "\n" + logView.getText());
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String t, int sp, int cor) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(sp);
        tv.setTextColor(cor);
        tv.setPadding(0, dp(6), 0, dp(6));
        return tv;
    }

    private Button botao(String t) {
        Button bt = new Button(this);
        bt.setText(t);
        bt.setTextColor(Color.BLACK);
        bt.setBackgroundTintList(ColorStateList.valueOf(ORANGE));
        return bt;
    }
}
