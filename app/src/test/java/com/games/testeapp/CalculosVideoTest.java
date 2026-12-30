package com.games.testeapp;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CalculosVideoTest {
    @Test
    public void escolheMaior169AteFullHd() {
        int[][] t = {{640, 480}, {3840, 2160}, {1280, 720}, {1920, 1080}, {1440, 1080}};
        assertArrayEquals(new int[]{1920, 1080}, CalculosVideo.escolherTamanho(t));
    }

    @Test
    public void prefere169MesmoMenor() {
        assertArrayEquals(new int[]{1280, 720},
                CalculosVideo.escolherTamanho(new int[][]{{1440, 1080}, {1280, 720}}));
    }

    @Test
    public void sem169UsaOMaiorQueCabe() {
        assertArrayEquals(new int[]{640, 480},
                CalculosVideo.escolherTamanho(new int[][]{{320, 240}, {640, 480}, {4000, 3000}}));
    }

    @Test
    public void orientacaoPorCamera() {
        assertEquals(90, CalculosVideo.orientacaoVideo(90, 0, false));
        assertEquals(0, CalculosVideo.orientacaoVideo(90, 270, false));
        assertEquals(270, CalculosVideo.orientacaoVideo(270, 0, true));
        assertEquals(0, CalculosVideo.orientacaoVideo(270, 270, true));
    }

    @Test
    public void formataTempo() {
        assertEquals("00:00", CalculosVideo.formatarTempo(999));
        assertEquals("01:05", CalculosVideo.formatarTempo(65_000));
        assertEquals("1:00:01", CalculosVideo.formatarTempo(3_601_000));
    }
}
