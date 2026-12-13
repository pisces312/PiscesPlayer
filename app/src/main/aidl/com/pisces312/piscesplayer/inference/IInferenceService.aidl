package com.pisces312.piscesplayer.inference;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import com.pisces312.piscesplayer.inference.IInferenceCallback;

interface IInferenceService {
    void run(int task, in Bundle parameters, in ParcelFileDescriptor[] inputs,
        in ParcelFileDescriptor[] outputs, IInferenceCallback callback);
    void cancel(IInferenceCallback callback);
}
