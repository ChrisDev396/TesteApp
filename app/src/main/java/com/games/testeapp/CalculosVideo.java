package com.games.testeapp;

import java.util.Locale;

/** Contas da gravação, sem dependência do Android para poderem ser testadas. */
final class CalculosVideo {
    private CalculosVideo() {}

    /** Maior tamanho 16:9 com até 1920x1080; sem nenhum 16:9, o maior que couber nesse limite. */
    static int[] escolherTamanho(int[][] tamanhos) {
        int[] melhor = null;
        boolean melhorEh169 = false;
        for (int[] t : tamanhos) {
            if (t[0] > 1920 || t[1] > 1080) continue;
            boolean eh169 = t[0] * 9 == t[1] * 16;
            boolean maior = melhor == null || t[0] * t[1] > melhor[0] * melhor[1];
            if (melhor == null || (eh169 && !melhorEh169) || (eh169 == melhorEh169 && maior)) {
                melhor = t;
                melhorEh169 = eh169;
            }
        }
        return melhor != null ? melhor : tamanhos[0];
    }

    /** Rotação gravada no vídeo para ele aparecer em pé. grausAparelho: 0, 90, 180 ou 270. */
    static int orientacaoVideo(int grausSensor, int grausAparelho, boolean frontal) {
        int aparelho = frontal ? -grausAparelho : grausAparelho;
        return (grausSensor + aparelho + 360) % 360;
    }

    static String formatarTempo(long ms) {
        long s = ms / 1000;
        return s >= 3600
                ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60);
    }
}
