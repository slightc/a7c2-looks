package app.a7c2.looks;

final class LiveAdjustments {
    // 预设色温和荧光灯补偿与 Sony Look Lab 的白平衡模型对应。
    enum WhiteBalance {
        CAMERA("手机自动", 55, 0), DAY("日光", 55, 0), SHADE("阴影", 75, 0), CLOUD("阴天", 65, 0),
        TUNGSTEN("白炽灯", 32, 0), FL_WARM("荧光灯 暖白", 30, .03), FL_COOL("荧光灯 冷白", 40, .03),
        FL_DAY("荧光灯 昼白", 50, .025), FL_SUN("荧光灯 日光", 65, .02), FLASH("闪光灯", 58, 0),
        MANUAL("自定色温", 55, 0);

        final String label;
        final int kelvin;
        final double tint;
        WhiteBalance(String label, int kelvin, double tint) {
            this.label = label;
            this.kelvin = kelvin;
            this.tint = tint;
        }
    }
    enum Control {
        CONTRAST("对比度", -9, 9, 0), HIGHLIGHTS("高光", -9, 9, 0),
        SHADOWS("阴影", -9, 9, 0), FADE("褪色", 0, 9, 0),
        SATURATION("饱和度", -9, 9, 0), SHARPNESS("锐度", -9, 9, 0),
        RANGE("锐度范围", 1, 5, 3), CLARITY("清晰度", -9, 9, 0),
        EXPOSURE("曝光补偿", -9, 9, 0), KELVIN("白平衡色温", 25, 99, 55),
        AMBER("白平衡 蓝 / 琥珀", -7, 7, 0), MAGENTA("白平衡 绿 / 品红", -7, 7, 0),
        WB_PRESET("白平衡预设", 0, WhiteBalance.values().length - 1, 0);

        final String label;
        final int min, max, initial;
        Control(String label, int min, int max, int initial) {
            this.label = label;
            this.min = min;
            this.max = max;
            this.initial = initial;
        }

        String format(int value) {
            if (this == EXPOSURE) return String.format(java.util.Locale.ROOT, "%+.1f EV", value / 3.0);
            if (this == KELVIN) return (value * 100) + " K";
            return Integer.toString(value);
        }
    }

    private static final double[] REFERENCE = whitePoint(5500);
    private final int[] values;

    LiveAdjustments(int[] state) {
        Control[] controls = Control.values();
        values = new int[controls.length];
        for (Control control : controls) {
            int i = control.ordinal();
            values[i] = state != null && i < state.length
                    ? Math.min(control.max, Math.max(control.min, state[i])) : control.initial;
        }
    }

    int[] snapshot() { return values.clone(); }
    int get(Control control) { return values[control.ordinal()]; }

    void set(Control control, int value) { values[control.ordinal()] = value; }

    boolean isNeutralBeforeLook() {
        WhiteBalance preset = WhiteBalance.values()[get(Control.WB_PRESET)];
        int temperature = preset == WhiteBalance.MANUAL ? get(Control.KELVIN) : preset.kelvin;
        return temperature == 55 && preset.tint == 0 && get(Control.EXPOSURE) == 0
                && get(Control.AMBER) == 0 && get(Control.MAGENTA) == 0;
    }

    void applyBeforeLook(int[] samples) {
        WhiteBalance preset = WhiteBalance.values()[get(Control.WB_PRESET)];
        int temperature = preset == WhiteBalance.MANUAL ? get(Control.KELVIN) : preset.kelvin;
        if (isNeutralBeforeLook()) return;
        double mired = 1e4 / temperature - 10.0 * get(Control.AMBER);
        double[] white = whitePoint(1e6 / Math.max(40, Math.min(600, mired)));
        double r = (REFERENCE[0] / white[0]) / (REFERENCE[1] / white[1]);
        double g = 1 - .02 * get(Control.MAGENTA) - preset.tint;
        double b = (REFERENCE[2] / white[2]) / (REFERENCE[1] / white[1]);
        double exposure = Math.pow(2, get(Control.EXPOSURE) / 3.0) / luma(r, g, b);
        int[] red = gain(r * exposure), green = gain(g * exposure), blue = gain(b * exposure);
        for (int i = 0; i < samples.length; i++) {
            int c = samples[i];
            samples[i] = rgb(red[c >> 16 & 255], green[c >> 8 & 255], blue[c & 255]);
        }
    }

    void applyAfterLook(int[] samples) {
        double contrast = 1 + get(Control.CONTRAST) * .055;
        double highlights = get(Control.HIGHLIGHTS) * .014, shadows = get(Control.SHADOWS) * .012;
        double fade = get(Control.FADE) * .016, saturation = 1 + get(Control.SATURATION) * .07;
        if (contrast == 1 && highlights == 0 && shadows == 0 && fade == 0 && saturation == 1) return;
        for (int i = 0; i < samples.length; i++) {
            int c = samples[i];
            double r = (c >> 16 & 255) / 255.0, g = (c >> 8 & 255) / 255.0, b = (c & 255) / 255.0;
            double l = luma(r, g, b);
            double shadowMask = smooth(0, .18, l) * (1 - smooth(.18, .62, l));
            double scale = Math.max(0, l + shadows * shadowMask + highlights * smooth(.38, .92, l)) / Math.max(.0001, l);
            r = curve(r * scale, contrast);
            g = curve(g * scale, contrast);
            b = curve(b * scale, contrast);
            l = luma(r, g, b);
            samples[i] = rgb(channel(l, r, saturation, fade), channel(l, g, saturation, fade),
                    channel(l, b, saturation, fade));
        }
    }

    private static double[] whitePoint(double k) {
        double x = k <= 4000 ? -2.661239e8 / (k*k*k) - 2.343589e5 / (k*k) + 877.6956 / k + .179910
                : -3.0258469e9 / (k*k*k) + 2.1070379e6 / (k*k) + 222.6347 / k + .240390;
        double y = k <= 2222 ? ((-1.1063814*x - 1.3481102)*x + 2.18555832)*x - .20219683
                : k <= 4000 ? ((-.9549476*x - 1.37418593)*x + 2.09137015)*x - .16748867
                : ((3.081758*x - 5.8733867)*x + 3.75112997)*x - .37001483;
        double X = x / y, Z = (1 - x - y) / y;
        return new double[]{3.2406*X - 1.5372 - .4986*Z, -.9689*X + 1.8758 + .0415*Z,
                .0557*X - .204 + 1.057*Z};
    }

    private static int[] gain(double gain) {
        int[] table = new int[256];
        for (int i = 0; i < table.length; i++) {
            double s = i / 255.0;
            double linear = gain * (s <= .04045 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4));
            table[i] = clip((int) Math.round(255 * (linear <= .0031308 ? 12.92 * linear
                    : 1.055 * Math.pow(linear, 1 / 2.4) - .055)));
        }
        return table;
    }

    private static double luma(double r, double g, double b) { return .2126*r + .7152*g + .0722*b; }
    private static double smooth(double a, double b, double x) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t*t*(3 - 2*t);
    }
    private static double curve(double x, double contrast) {
        double t = Math.max(0, Math.min(1, x));
        double a = Math.pow(t, contrast);
        return a / (a + Math.pow(1 - t, contrast));
    }
    private static int channel(double luma, double c, double saturation, double fade) {
        return clip((int) Math.round(255 * (fade + (luma + (c - luma) * saturation) * (1 - fade * .7))));
    }
    static int clip(int c) { return Math.min(255, Math.max(0, c)); }
    static int rgb(int r, int g, int b) { return 0xff000000 | r << 16 | g << 8 | b; }
}
