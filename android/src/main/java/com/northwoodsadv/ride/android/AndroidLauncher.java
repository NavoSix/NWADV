package com.northwoodsadv.ride.android;

import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;

import com.badlogic.gdx.backends.android.AndroidApplication;
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
import com.northwoodsadv.ride.NwadvGame;
import com.northwoodsadv.ride.Platform;

public class AndroidLauncher extends AndroidApplication implements Platform {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AndroidApplicationConfiguration config = new AndroidApplicationConfiguration();
        config.useAccelerometer = false;
        config.useCompass = false;
        config.useGyroscope = false;
        config.useImmersiveMode = true;
        config.numSamples = 2;
        config.depth = 24;
        initialize(new NwadvGame(this, null, false), config);
    }

    @Override
    public boolean isTouchDevice() {
        return true;
    }

    @Override
    public void vibrate(int millis) {
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v == null || !v.hasVibrator()) return;
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(millis, VibrationEffect.DEFAULT_AMPLITUDE));
        else v.vibrate(millis);
    }
}
