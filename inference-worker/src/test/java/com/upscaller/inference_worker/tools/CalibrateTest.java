package com.upscaller.inference_worker.tools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalibrateTest {

    @Test
    void leastSquaresRecoversLinearModel() {
        double[][] pts = {{0.1, 2 * 0.1 + 5}, {0.5, 2 * 0.5 + 5}, {1.0, 7}, {2.0, 9}};
        double[] fit = Calibrate.fit(pts);
        assertEquals(2.0, fit[0], 1e-9);
        assertEquals(5.0, fit[1], 1e-9);
        assertEquals(0.0, Calibrate.meanAbsPctError(fit, pts), 1e-12);
    }

    @Test
    void errorMetricIsRelative() {
        assertEquals(0.1, Calibrate.meanAbsPctError(new double[]{1, 0}, new double[][]{{110, 100}}), 1e-9);
    }

    @Test
    void measuresBicubic() {
        double[][] m = Calibrate.measure(new com.upscaller.inference_worker.inference.BicubicUpscaleEngine(), 2,
                new int[][]{{32, 32}, {64, 64}}, 1);
        assertEquals(2, m.length);
        assertTrue(m[1][0] > m[0][0]);
    }
}
