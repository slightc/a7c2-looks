package app.a7c2.looks;

import java.nio.file.Files;
import java.nio.file.Paths;

/** Render packed RGB24 through the same still-image path as PreviewCache. */
public final class Render {
    public static void main(String[] args) throws Exception {
        byte[] input = Files.readAllBytes(Paths.get(args[1]));
        if (input.length % 3 != 0) throw new IllegalArgumentException("Expected RGB24");
        int[] pixels = new int[input.length / 3];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xff000000 | (input[i*3]&255)<<16 | (input[i*3+1]&255)<<8 | input[i*3+2]&255;
        }
        new PreviewColor(Files.readAllBytes(Paths.get(args[0]))).apply(pixels);
        for (int i = 0; i < pixels.length; i++) {
            input[i*3] = (byte)(pixels[i]>>>16);
            input[i*3+1] = (byte)(pixels[i]>>>8);
            input[i*3+2] = (byte)pixels[i];
        }
        Files.write(Paths.get(args[2]), input);
    }
}
