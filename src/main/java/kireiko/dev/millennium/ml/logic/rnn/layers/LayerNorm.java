package kireiko.dev.millennium.ml.logic.rnn.layers;

public final class LayerNorm {
    private static final double EPS = 1e-5;

    public static final class Cache {
        public double mean;
        public double invStd;
        public double[] x;
        public double[] xHat;
    }

    public static double[] forward(double[] x, double[] gamma, double[] beta, int off, Cache c) {
        double[] out = new double[x.length];
        forwardInto(x, gamma, beta, off, c, out);
        return out;
    }

    static void forwardInto(double[] x, double[] gamma, double[] beta, int off, Cache c, double[] out) {
        int n = x.length;
        double mean = 0.0;
        for (double v : x) mean += v;
        mean /= n;

        double var = 0.0;
        for (double v : x) {
            double d = v - mean;
            var += d * d;
        }
        var /= n;

        double invStd = 1.0 / Math.sqrt(var + EPS);

        double[] xHat = c == null ? null : new double[n];
        for (int i = 0; i < n; i++) {
            double normalized = (x[i] - mean) * invStd;
            if (xHat != null) {
                xHat[i] = normalized;
            }
            out[i] = gamma[off + i] * normalized + beta[off + i];
        }

        if (c != null) {
            c.mean = mean;
            c.invStd = invStd;
            c.x = x;
            c.xHat = xHat;
        }
    }

    public static double[] backward(double[] dY, double[] gamma, int off, Cache c, double[] dGamma, double[] dBeta) {
        int n = dY.length;

        double[] dXhat = new double[n];
        for (int i = 0; i < n; i++) {
            dGamma[off + i] += dY[i] * c.xHat[i];
            dBeta[off + i] += dY[i];
            dXhat[i] = dY[i] * gamma[off + i];
        }

        double sumDXhat = 0.0;
        double sumDXhatXhat = 0.0;
        for (int i = 0; i < n; i++) {
            sumDXhat += dXhat[i];
            sumDXhatXhat += dXhat[i] * c.xHat[i];
        }

        double[] dX = new double[n];
        double invN = 1.0 / n;
        for (int i = 0; i < n; i++) {
            dX[i] = c.invStd * (dXhat[i] - invN * sumDXhat - c.xHat[i] * invN * sumDXhatXhat);
        }
        return dX;
    }
}
