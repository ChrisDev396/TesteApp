package com.games.testeapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.MediaRecorder;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.OrientationEventListener;
import android.view.Surface;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Dona da câmera e da gravação. Enquanto grava, roda em primeiro plano (com notificação), então a
 * gravação continua quando a tela do app fecha. Tudo aqui acontece na thread principal.
 */
public class GravacaoService extends Service {
    static final String ACAO_GRAVAR = "com.games.testeapp.GRAVAR";
    static final String ACAO_PARAR = "com.games.testeapp.PARAR";

    private static final String TAG = "Gravacao";
    private static final String CANAL_GRAVACAO = "gravacao";
    private static final String CANAL_AVISOS = "avisos";
    private static final int ID_GRAVANDO = 1;
    private static final int ID_AVISO = 2;
    /** Um MP4 do MediaRecorder tem limite de 4 GB; perto disso, continua em outro arquivo. */
    private static final long TAMANHO_MAXIMO = 3_900_000_000L;

    interface Ouvinte {
        void aoMudarEstado();

        void aoAvisar(int mensagem);
    }

    class Conexao extends Binder {
        GravacaoService servico() {
            return GravacaoService.this;
        }
    }

    private final Handler principal = new Handler(Looper.getMainLooper());
    private CameraManager cameras;
    private NotificationManager notificacoes;
    private PowerManager.WakeLock bloqueio;
    private OrientationEventListener sensorOrientacao;
    private int grausAparelho;
    private Ouvinte ouvinte;

    private boolean frontal;
    private String idCamera;
    private int grausSensor;
    private Size tamanho;
    private CameraDevice camera;
    private boolean abrindo;
    private boolean reabriu;
    private CameraCaptureSession sessao;
    /** Descarta respostas de câmeras e sessões que já foram substituídas. */
    private int versaoCamera;
    private int versaoSessao;

    private SurfaceTexture texturaPrevia;
    private Surface previa;

    private MediaRecorder gravador;
    private boolean gravadorIniciado;
    private ArquivoVideo arquivo;
    private long inicio;

    @Override
    public void onCreate() {
        super.onCreate();
        cameras = (CameraManager) getSystemService(CAMERA_SERVICE);
        notificacoes = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        bloqueio = ((PowerManager) getSystemService(POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TesteApp:gravacao");
        bloqueio.setReferenceCounted(false);
        sensorOrientacao = new OrientationEventListener(this) {
            @Override
            public void onOrientationChanged(int graus) {
                if (graus != ORIENTATION_UNKNOWN) grausAparelho = (graus + 45) / 90 * 90 % 360;
            }
        };
        sensorOrientacao.enable();
        if (Build.VERSION.SDK_INT >= 26) {
            notificacoes.createNotificationChannel(new NotificationChannel(CANAL_GRAVACAO,
                    getString(R.string.canal_gravacao), NotificationManager.IMPORTANCE_LOW));
            notificacoes.createNotificationChannel(new NotificationChannel(CANAL_AVISOS,
                    getString(R.string.canal_avisos), NotificationManager.IMPORTANCE_DEFAULT));
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return new Conexao();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String acao = intent == null ? null : intent.getAction();
        if (ACAO_GRAVAR.equals(acao)) {
            boolean nova = gravador == null;
            if (nova) inicio = SystemClock.elapsedRealtime();
            // Obrigatório a cada startForegroundService, mesmo num toque repetido.
            startForeground(ID_GRAVANDO, notificacaoGravando());
            if (nova) {
                notificacoes.cancel(ID_AVISO);
                iniciarGravacao();
            }
        } else if (gravador != null) {
            pararGravacao();
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (gravador != null) encerrarArquivo();
        fecharCamera();
        sensorOrientacao.disable();
        if (bloqueio.isHeld()) bloqueio.release();
        super.onDestroy();
    }

    // ---- Usado pela tela ----

    void definirOuvinte(Ouvinte novo) {
        ouvinte = novo;
    }

    boolean gravando() {
        return gravador != null;
    }

    long duracao() {
        return SystemClock.elapsedRealtime() - inicio;
    }

    Size tamanho() {
        return tamanho;
    }

    int grausSensor() {
        return grausSensor;
    }

    void mostrarPrevia(SurfaceTexture textura) {
        if (textura == texturaPrevia) return;
        if (!escolherCamera()) return;
        texturaPrevia = textura;
        textura.setDefaultBufferSize(tamanho.getWidth(), tamanho.getHeight());
        previa = new Surface(textura);
        configurar();
        avisarEstado();
    }

    void esconderPrevia() {
        if (previa == null) return;
        texturaPrevia = null;
        previa = null;
        configurar();
    }

    void trocarCamera() {
        if (gravando()) return;
        SurfaceTexture textura = texturaPrevia;
        fecharCamera();
        frontal = !frontal;
        idCamera = null;
        texturaPrevia = null;
        previa = null;
        if (textura != null) mostrarPrevia(textura);
    }

    void pararGravacao() {
        if (gravador == null) return;
        finalizar(encerrarArquivo() ? R.string.video_salvo : R.string.erro_gravar);
    }

    // ---- Câmera ----

    private boolean escolherCamera() {
        if (idCamera != null) return true;
        try {
            int lado = frontal ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
            String escolhida = null;
            for (String id : cameras.getCameraIdList()) {
                Integer l = cameras.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (escolhida == null || (l != null && l == lado)) {
                    escolhida = id;
                    if (l != null && l == lado) break;
                }
            }
            if (escolhida == null) throw new IllegalStateException("Aparelho sem câmera");
            CameraCharacteristics c = cameras.getCameraCharacteristics(escolhida);
            Integer l = c.get(CameraCharacteristics.LENS_FACING);
            frontal = l != null && l == CameraCharacteristics.LENS_FACING_FRONT;
            grausSensor = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Size[] opcoes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    .getOutputSizes(MediaRecorder.class);
            int[][] tamanhos = new int[opcoes.length][];
            for (int i = 0; i < opcoes.length; i++) {
                tamanhos[i] = new int[]{opcoes[i].getWidth(), opcoes[i].getHeight()};
            }
            int[] t = CalculosVideo.escolherTamanho(tamanhos);
            tamanho = new Size(t[0], t[1]);
            idCamera = escolhida;
            return true;
        } catch (CameraAccessException | RuntimeException e) {
            Log.e(TAG, "Falha ao escolher a câmera", e);
            avisar(R.string.erro_camera);
            return false;
        }
    }

    /** Deixa a câmera enviando imagem só para o que está em uso agora: prévia, gravador ou ambos. */
    private void configurar() {
        final int versao = ++versaoSessao;
        final List<Surface> destinos = new ArrayList<>();
        if (previa != null) destinos.add(previa);
        if (gravador != null) destinos.add(gravador.getSurface());
        if (destinos.isEmpty()) {
            fecharCamera();
            return;
        }
        if (camera == null) {
            if (!abrindo) abrirCamera();
            return;
        }
        try {
            camera.createCaptureSession(destinos, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession nova) {
                    if (versao != versaoSessao || camera == null) return;
                    sessao = nova;
                    try {
                        CaptureRequest.Builder pedido = camera.createCaptureRequest(gravador != null
                                ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW);
                        for (Surface s : destinos) pedido.addTarget(s);
                        nova.setRepeatingRequest(pedido.build(), null, principal);
                        reabriu = false;
                        if (gravador != null && !gravadorIniciado) {
                            gravador.start();
                            gravadorIniciado = true;
                        }
                    } catch (CameraAccessException | RuntimeException e) {
                        falhaSessao(e);
                    }
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession falha) {
                    if (versao == versaoSessao) falhaSessao(null);
                }
            }, principal);
        } catch (CameraAccessException | RuntimeException e) {
            falhaSessao(e);
        }
    }

    /** Alguns aparelhos recusam trocar os destinos com a câmera aberta: reabre uma vez e segue gravando. */
    private void falhaSessao(Exception e) {
        if (reabriu) {
            falhaCamera(e);
            return;
        }
        Log.w(TAG, "Sessão recusada; reabrindo a câmera", e);
        reabriu = true;
        fecharCamera();
        configurar();
    }

    private void abrirCamera() {
        final int versao = ++versaoCamera;
        abrindo = true;
        try {
            cameras.openCamera(idCamera, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice aberta) {
                    if (versao != versaoCamera) {
                        aberta.close();
                        return;
                    }
                    abrindo = false;
                    camera = aberta;
                    configurar();
                }

                @Override
                public void onDisconnected(CameraDevice perdida) {
                    perdida.close();
                    if (versao == versaoCamera) falhaCamera(null);
                }

                @Override
                public void onError(CameraDevice perdida, int erro) {
                    Log.e(TAG, "Erro da câmera: " + erro);
                    perdida.close();
                    if (versao == versaoCamera) falhaCamera(null);
                }
            }, principal);
        } catch (CameraAccessException | RuntimeException e) {
            falhaCamera(e);
        }
    }

    private void fecharCamera() {
        versaoCamera++;
        versaoSessao++;
        abrindo = false;
        sessao = null;
        if (camera != null) camera.close();
        camera = null;
    }

    /** Perdeu a câmera: salva o que já foi gravado. A prévia volta quando a tela reabrir. */
    private void falhaCamera(Exception e) {
        Log.e(TAG, "Falha na câmera", e);
        boolean gravava = gravador != null;
        boolean salvou = gravava && encerrarArquivo();
        fecharCamera();
        reabriu = false;
        texturaPrevia = null;
        previa = null;
        if (gravava) finalizar(salvou ? R.string.gravacao_interrompida : R.string.erro_gravar);
        else avisar(R.string.erro_camera);
    }

    // ---- Gravação ----

    private void iniciarGravacao() {
        try {
            if (!escolherCamera()) throw new IOException("Sem câmera");
            arquivo = new ArquivoVideo(this);
            gravador = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            gravadorIniciado = false;
            gravador.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            gravador.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            gravador.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            gravador.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            gravador.setVideoSize(tamanho.getWidth(), tamanho.getHeight());
            gravador.setVideoFrameRate(30);
            gravador.setVideoEncodingBitRate(tamanho.getHeight() >= 1080 ? 10_000_000 : 5_000_000);
            gravador.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            gravador.setAudioSamplingRate(44_100);
            gravador.setAudioEncodingBitRate(128_000);
            gravador.setOrientationHint(CalculosVideo.orientacaoVideo(grausSensor, grausAparelho, frontal));
            gravador.setMaxFileSize(TAMANHO_MAXIMO);
            gravador.setOutputFile(arquivo.descritor());
            gravador.setOnInfoListener((g, tipo, extra) -> {
                if (g == gravador && tipo == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) {
                    encerrarArquivo();
                    iniciarGravacao();
                }
            });
            gravador.setOnErrorListener((g, tipo, extra) -> {
                if (g != gravador) return;
                Log.e(TAG, "Erro do gravador: " + tipo + " " + extra);
                finalizar(encerrarArquivo() ? R.string.gravacao_interrompida : R.string.erro_gravar);
            });
            gravador.prepare();
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Falha ao iniciar a gravação", e);
            encerrarArquivo();
            finalizar(R.string.erro_gravar);
            return;
        }
        bloqueio.acquire();
        configurar();
        avisarEstado();
    }

    /** Fecha o vídeo atual. Retorna false, e apaga o arquivo, se nada chegou a ser gravado. */
    private boolean encerrarArquivo() {
        boolean salvou = false;
        if (sessao != null) {
            try {
                sessao.stopRepeating();
            } catch (CameraAccessException | RuntimeException ignorado) {
                // A câmera já fechou; o vídeo ainda pode ser concluído.
            }
        }
        if (gravador != null) {
            try {
                gravador.stop();
                salvou = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "Nada foi gravado", e);
            }
            gravador.release();
            gravador = null;
        }
        if (arquivo != null) {
            if (salvou) arquivo.concluir();
            else arquivo.descartar();
            arquivo = null;
        }
        return salvou;
    }

    private void finalizar(int mensagem) {
        if (bloqueio.isHeld()) bloqueio.release();
        // Antes da câmera, que pode demorar a responder.
        stopForeground(true);
        avisar(mensagem);
        avisarEstado();
        configurar();
        stopSelf();
    }

    // ---- Avisos ----

    private void avisarEstado() {
        if (ouvinte != null) ouvinte.aoMudarEstado();
    }

    /** Com a tela aberta o aviso aparece nela; fora do app, vira notificação. */
    private void avisar(int mensagem) {
        if (ouvinte != null) {
            ouvinte.aoAvisar(mensagem);
            return;
        }
        notificacoes.notify(ID_AVISO, construtor(CANAL_AVISOS)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(mensagem))
                .setStyle(new Notification.BigTextStyle().bigText(getString(mensagem)))
                .setAutoCancel(true)
                .build());
    }

    private Notification notificacaoGravando() {
        PendingIntent parar = PendingIntent.getService(this, 1,
                new Intent(this, GravacaoService.class).setAction(ACAO_PARAR), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder n = construtor(CANAL_GRAVACAO)
                .setContentTitle(getString(R.string.notificacao_gravando))
                .setContentText(getString(R.string.notificacao_abrir))
                .setOngoing(true)
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - duracao())
                .setShowWhen(true)
                .addAction(new Notification.Action.Builder(null, getString(R.string.parar), parar).build());
        if (Build.VERSION.SDK_INT >= 31) {
            n.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return n.build();
    }

    private Notification.Builder construtor(String canal) {
        Notification.Builder n = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, canal) : new Notification.Builder(this);
        return n.setSmallIcon(R.drawable.ic_gravando)
                .setColor(0xFFE53935)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
    }
}
