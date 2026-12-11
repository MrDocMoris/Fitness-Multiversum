package de.mrdocmoris.fitness;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Liest alle ~15 Minuten den Schrittzähler (auch bei geschlossener App). */
public class StepWorker extends Worker {
    public StepWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    @NonNull @Override
    public Result doWork() {
        long c = StepStore.read(getApplicationContext(), 5000);
        if (c >= 0) StepStore.sample(getApplicationContext(), c);
        return Result.success();
    }
}
