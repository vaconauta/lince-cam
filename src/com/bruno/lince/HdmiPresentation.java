package com.bruno.lince;

import android.app.Presentation;
import android.content.Context;
import android.os.Bundle;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/** Saída limpa em tela externa (HDMI/USB-C): uma Presentation com SurfaceView que o GL usa como 2ª janela. */
public final class HdmiPresentation extends Presentation {
    public interface Listener { void onSurface(Surface s, int w, int h); }

    private final Listener listener;
    private SurfaceView sv;

    public HdmiPresentation(Context c, Display d, Listener l) {
        super(c, d);
        listener = l;
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sv = new SurfaceView(getContext());
        setContentView(sv);
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { emit(h); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { emit(h); }
            @Override public void surfaceDestroyed(SurfaceHolder h) {
                if (listener != null) listener.onSurface(null, 0, 0);
            }
        });
    }

    private void emit(SurfaceHolder h) {
        if (listener != null) {
            android.graphics.Rect f = h.getSurfaceFrame();
            listener.onSurface(h.getSurface(), f.width(), f.height());
        }
    }
}
