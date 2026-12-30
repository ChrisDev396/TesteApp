package com.games.testeapp;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Size;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity
        implements GravacaoService.Ouvinte, TextureView.SurfaceTextureListener {
    private final Handler principal = new Handler(Looper.getMainLooper());
    private TextureView previa;
    private TextView tempo;
    private TextView dica;
    private View botaoGravar;
    private View botaoTrocar;
    private GravacaoService servico;

    private final ServiceConnection conexao = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName nome, IBinder binder) {
            servico = ((GravacaoService.Conexao) binder).servico();
            servico.definirOuvinte(MainActivity.this);
            mostrarPrevia();
            aoMudarEstado();
        }

        @Override
        public void onServiceDisconnected(ComponentName nome) {
            servico = null;
        }
    };

    private final Runnable relogio = new Runnable() {
        @Override
        public void run() {
            if (servico == null || !servico.gravando()) return;
            tempo.setText(CalculosVideo.formatarTempo(servico.duracao()));
            principal.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        setContentView(R.layout.activity_main);
        previa = findViewById(R.id.previa);
        tempo = findViewById(R.id.tempo);
        dica = findViewById(R.id.dica);
        botaoGravar = findViewById(R.id.gravar);
        botaoTrocar = findViewById(R.id.trocar);
        previa.setSurfaceTextureListener(this);
        botaoGravar.setOnClickListener(v -> tocarGravar());
        botaoTrocar.setOnClickListener(v -> {
            if (servico != null && temPermissoes()) servico.trocarCamera();
        });
        if (estado == null && !temPermissoes()) pedirPermissoes();
    }

    @Override
    protected void onStart() {
        super.onStart();
        bindService(new Intent(this, GravacaoService.class), conexao, BIND_AUTO_CREATE);
        aoMudarEstado();
    }

    @Override
    protected void onStop() {
        principal.removeCallbacks(relogio);
        if (servico != null) {
            servico.definirOuvinte(null);
            servico.esconderPrevia();
            servico = null;
        }
        unbindService(conexao);
        super.onStop();
    }

    private void tocarGravar() {
        if (servico == null) return;
        if (servico.gravando()) {
            servico.pararGravacao();
        } else if (temPermissoes()) {
            Intent gravar = new Intent(this, GravacaoService.class).setAction(GravacaoService.ACAO_GRAVAR);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(gravar);
            else startService(gravar);
        } else {
            pedirPermissoes();
        }
    }

    // ---- Permissões ----

    private static List<String> obrigatorias() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.CAMERA);
        p.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT <= 28) p.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        return p;
    }

    private boolean temPermissoes() {
        for (String p : obrigatorias()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    private void pedirPermissoes() {
        List<String> p = obrigatorias();
        // Opcional: sem ela a gravação funciona, mas o botão "Parar" não aparece na notificação.
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(p.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int codigo, String[] permissoes, int[] resultados) {
        super.onRequestPermissionsResult(codigo, permissoes, resultados);
        if (permissoes.length == 0) return;
        if (!temPermissoes()) {
            for (String p : obrigatorias()) {
                if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED
                        && !shouldShowRequestPermissionRationale(p)) {
                    // O Android não pergunta mais: só dá para liberar nas configurações.
                    aoAvisar(R.string.permissao_negada);
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null)));
                    break;
                }
            }
        }
        mostrarPrevia();
        aoMudarEstado();
    }

    // ---- Prévia ----

    private void mostrarPrevia() {
        if (servico != null && previa.isAvailable() && temPermissoes()) {
            servico.mostrarPrevia(previa.getSurfaceTexture());
        }
    }

    /** Preenche a tela sem distorcer a imagem, cortando as sobras. */
    private void ajustarPrevia() {
        Size t = servico == null ? null : servico.tamanho();
        float largura = previa.getWidth();
        float altura = previa.getHeight();
        if (t == null || largura == 0 || altura == 0) return;
        boolean deitado = servico.grausSensor() % 180 == 0;
        float w = deitado ? t.getWidth() : t.getHeight();
        float h = deitado ? t.getHeight() : t.getWidth();
        int giro = getWindowManager().getDefaultDisplay().getRotation();
        boolean virado = giro % 2 == 1;
        float escala = Math.max(largura / (virado ? h : w), altura / (virado ? w : h));
        Matrix m = new Matrix();
        m.setScale(w * escala / largura, h * escala / altura, largura / 2, altura / 2);
        m.postRotate(-90 * giro, largura / 2, altura / 2);
        previa.setTransform(m);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture textura, int largura, int altura) {
        mostrarPrevia();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture textura, int largura, int altura) {
        ajustarPrevia();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture textura) {
        if (servico != null) servico.esconderPrevia();
        // A câmera ainda pode estar usando a textura enquanto troca de sessão.
        principal.postDelayed(textura::release, 2000);
        return false;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture textura) {}

    // ---- Estado vindo do serviço ----

    @Override
    public void aoMudarEstado() {
        boolean gravando = servico != null && servico.gravando();
        botaoGravar.setActivated(gravando);
        botaoGravar.setContentDescription(getString(gravando ? R.string.parar : R.string.gravar));
        botaoTrocar.setVisibility(gravando ? View.GONE : View.VISIBLE);
        tempo.setVisibility(gravando ? View.VISIBLE : View.GONE);
        dica.setText(gravando ? R.string.dica_gravando
                : temPermissoes() ? R.string.dica_pronto : R.string.dica_permissao);
        if (gravando) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ajustarPrevia();
        principal.removeCallbacks(relogio);
        relogio.run();
    }

    @Override
    public void aoAvisar(int mensagem) {
        Toast.makeText(this, mensagem, Toast.LENGTH_LONG).show();
    }
}
