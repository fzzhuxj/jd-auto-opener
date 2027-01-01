package com.jdauto.opener;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 手机本地离线中文 OCR（ML Kit 内置模型，不联网、不依赖电脑）。 */
public class OcrEngine {
    public static class Line {
        public String text;
        public int x1, y1, x2, y2;
        public double cx() { return (x1 + x2) / 2.0; }
        public double cy() { return (y1 + y2) / 2.0; }
    }

    private static volatile TextRecognizer recognizer;
    private static volatile boolean initFailed = false;

    private static synchronized TextRecognizer get() {
        if (recognizer == null && !initFailed) {
            try {
                recognizer = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
            } catch (Throwable t) {
                initFailed = true;
            }
        }
        return recognizer;
    }

    public static List<Line> ocr(Bitmap bmp) {
        List<Line> out = new ArrayList<>();
        TextRecognizer r = get();
        if (r == null || bmp == null) return out;
        try {
            InputImage img = InputImage.fromBitmap(bmp, 0);
            Text result = Tasks.await(r.process(img), 15, TimeUnit.SECONDS);
            for (Text.TextBlock block : result.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    Rect b = line.getBoundingBox();
                    String t = line.getText() != null ? line.getText().replace(" ", "").trim() : "";
                    if (b != null && !t.isEmpty()) {
                        Line l = new Line();
                        l.text = t;
                        l.x1 = b.left; l.y1 = b.top; l.x2 = b.right; l.y2 = b.bottom;
                        out.add(l);
                    }
                }
            }
        } catch (Exception e) {
            android.util.Log.w("JdAutoBot", "OCR 识别异常/超时 " + e);
        }
        return out;
    }
}
