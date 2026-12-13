package com.pisces312.piscesplayer.inference;

import android.os.Bundle;

oneway interface IInferenceCallback {
    void progress(int phase, int done, int total);
    void finished(in Bundle result);
    void failed(String message);
}
