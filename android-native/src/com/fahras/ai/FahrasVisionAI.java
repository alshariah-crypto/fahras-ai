package com.fahras.ai;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;

import org.tensorflow.lite.Interpreter;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Offline Neural Image Classifier powered by TensorFlow Lite + MobileNet V1 (1,001 classes)
 * with Bilingual English + Arabic semantic tag mapping for Fahras AI v9.0.
 */
public class FahrasVisionAI {
    private static final String MODEL_PATH = "ml/mobilenet_v1_1.0_224_quant.tflite";
    private static final String LABELS_PATH = "ml/labels_mobilenet_quant_v1_224.txt";
    private static final int INPUT_SIZE = 224;

    private static volatile FahrasVisionAI instance;
    private Interpreter interpreter;
    private final List<String> labels = new ArrayList<>();
    private boolean ready = false;

    private FahrasVisionAI(Context ctx) {
        try {
            AssetFileDescriptor afd = ctx.getAssets().openFd(MODEL_PATH);
            FileInputStream fis = new FileInputStream(afd.getFileDescriptor());
            FileChannel fc = fis.getChannel();
            MappedByteBuffer modelBuf = fc.map(FileChannel.MapMode.READ_ONLY, afd.getStartOffset(), afd.getDeclaredLength());
            Interpreter.Options opts = new Interpreter.Options();
            opts.setNumThreads(2);
            interpreter = new Interpreter(modelBuf, opts);
            fis.close();
            afd.close();

            BufferedReader br = new BufferedReader(new InputStreamReader(ctx.getAssets().open(LABELS_PATH)));
            String line;
            while ((line = br.readLine()) != null) {
                labels.add(line.trim());
            }
            br.close();
            ready = (interpreter != null && !labels.isEmpty());
        } catch (Throwable ignored) {
            ready = false;
        }
    }

    public static FahrasVisionAI getInstance(Context ctx) {
        if (instance == null) {
            synchronized (FahrasVisionAI.class) {
                if (instance == null) {
                    instance = new FahrasVisionAI(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    public synchronized List<String> classifyBitmap(Bitmap src) {
        Set<String> out = new LinkedHashSet<>();
        if (!ready || src == null || interpreter == null) return new ArrayList<>(out);
        try {
            Bitmap scaled = (src.getWidth() == INPUT_SIZE && src.getHeight() == INPUT_SIZE)
                    ? src
                    : Bitmap.createScaledBitmap(src, INPUT_SIZE, INPUT_SIZE, true);

            int[] pixels = new int[INPUT_SIZE * INPUT_SIZE];
            scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE);
            if (scaled != src) scaled.recycle();

            ByteBuffer input = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3);
            input.order(ByteOrder.nativeOrder());
            for (int px : pixels) {
                input.put((byte) ((px >> 16) & 0xFF));
                input.put((byte) ((px >> 8) & 0xFF));
                input.put((byte) (px & 0xFF));
            }
            input.rewind();

            byte[][] probs = new byte[1][labels.size()];
            interpreter.run(input, probs);

            // Pick top 3 classes above 20% confidence
            int[] bestIdx = new int[]{-1, -1, -1};
            int[] bestScore = new int[]{0, 0, 0};
            for (int i = 1; i < labels.size(); i++) {
                int sc = probs[0][i] & 0xFF;
                if (sc < 51) continue; // < 20%
                if (sc > bestScore[0]) {
                    bestScore[2] = bestScore[1]; bestIdx[2] = bestIdx[1];
                    bestScore[1] = bestScore[0]; bestIdx[1] = bestIdx[0];
                    bestScore[0] = sc; bestIdx[0] = i;
                } else if (sc > bestScore[1]) {
                    bestScore[2] = bestScore[1]; bestIdx[2] = bestIdx[1];
                    bestScore[1] = sc; bestIdx[1] = i;
                } else if (sc > bestScore[2]) {
                    bestScore[2] = sc; bestIdx[2] = i;
                }
            }

            for (int idx : bestIdx) {
                if (idx <= 0 || idx >= labels.size()) continue;
                String rawLabel = labels.get(idx).toLowerCase(Locale.US);
                for (String w : rawLabel.split("[\\s,_-]+")) {
                    if (w.length() >= 3) out.add(w);
                }
                addArabicTagsForLabel(rawLabel, out);
            }
        } catch (Throwable ignored) {}
        return new ArrayList<>(out);
    }

    private static void addArabicTagsForLabel(String l, Set<String> out) {
        if (hasAny(l, "car", "sedan", "coupe", "convertible", "minivan", "jeep", "cab", "taxi", "racer", "limousine", "pickup", "truck", "van", "bus", "ambulance", "police", "beach wagon", "model t")) {
            out.add("سيارة"); out.add("سياره"); out.add("مركبة"); out.add("مركبه"); out.add("موتر"); out.add("car"); out.add("vehicle");
        }
        if (hasAny(l, "moped", "scooter", "motorcycle", "bicycle", "tricycle", "unicycle")) {
            out.add("دراجة"); out.add("دراجه"); out.add("سيكل"); out.add("دباب"); out.add("bike");
        }
        if (hasAny(l, "airliner", "warplane", "aircraft", "airplane", "plane", "space shuttle", "balloon", "parachute")) {
            out.add("طائرة"); out.add("طائره"); out.add("طيارة"); out.add("طياره"); out.add("طيران"); out.add("airplane");
        }
        if (hasAny(l, "boat", "ship", "yacht", "sailboat", "canoe", "catamaran", "liner", "speedboat", "lifeboat")) {
            out.add("قارب"); out.add("سفينة"); out.add("سفينه"); out.add("يخت"); out.add("بحر"); out.add("boat");
        }
        if (hasAny(l, "cat", "tabby", "persian", "siamese", "lynx", "cougar", "leopard", "tiger", "lion")) {
            out.add("قطة"); out.add("قطه"); out.add("قط"); out.add("حيوان"); out.add("cat");
        }
        if (hasAny(l, "dog", "puppy", "retriever", "terrier", "poodle", "husky", "shepherd", "pug", "bulldog", "spaniel", "hound", "beagle", "collie", "chihuahua", "pomeranian", "rottweiler", "doberman", "boxer", "dalmatian")) {
            out.add("كلب"); out.add("جرو"); out.add("حيوان"); out.add("dog");
        }
        if (hasAny(l, "bird", "eagle", "owl", "kite", "vulture", "parrot", "macaw", "peacock", "duck", "swan", "flamingo", "pelican", "hen", "rooster", "ostrich", "penguin")) {
            out.add("طائر"); out.add("طير"); out.add("عصفور"); out.add("صقر"); out.add("حيوان"); out.add("bird");
        }
        if (hasAny(l, "horse", "sorrel", "zebra", "pony")) {
            out.add("حصان"); out.add("خيل"); out.add("حيوان"); out.add("horse");
        }
        if (hasAny(l, "camel", "gazelle", "impala", "ibex", "ram", "sheep", "goat")) {
            out.add("جمل"); out.add("ناقة"); out.add("غزال"); out.add("حيوان"); out.add("camel");
        }
        if (hasAny(l, "fish", "goldfish", "shark", "whale", "dolphin", "stingray")) {
            out.add("سمك"); out.add("سمكة"); out.add("سمكه"); out.add("بحر"); out.add("fish");
        }
        if (hasAny(l, "pizza", "burger", "cheeseburger", "hotdog", "sandwich", "bagel", "pretzel", "burrito", "plate", "soup", "steak", "meat", "salad", "broccoli", "cauliflower", "cucumber", "mushroom", "orange", "lemon", "banana", "apple", "strawberry", "pineapple", "pomegranate", "cake", "chocolate", "ice cream", "coffee", "espresso", "cup", "mug", "teapot")) {
            out.add("طعام"); out.add("اكل"); out.add("وجبة"); out.add("وجبه"); out.add("قهوة"); out.add("قهوه"); out.add("food"); out.add("meal");
        }
        if (hasAny(l, "laptop", "notebook", "desktop", "monitor", "screen", "keyboard", "mouse", "ipod", "cellular", "telephone", "television", "camera", "reflex", "printer", "projector")) {
            out.add("هاتف"); out.add("جوال"); out.add("لابتوب"); out.add("كمبيوتر"); out.add("شاشة"); out.add("شاشه"); out.add("كاميرا");
        }
        if (hasAny(l, "book", "jacket", "envelope", "menu", "newspaper", "binder", "crossword")) {
            out.add("كتاب"); out.add("مستند"); out.add("ورقة"); out.add("ورقه"); out.add("وثيقة"); out.add("وثيقه");
        }
        if (hasAny(l, "mosque", "dome", "palace", "castle", "monastery", "church", "bell cote", "obelisk", "beacon", "bridge")) {
            out.add("مسجد"); out.add("مبنى"); out.add("برج"); out.add("عمارة"); out.add("عماره"); out.add("مدينة");
        }
        if (hasAny(l, "mountain", "alp", "volcano", "cliff", "valley", "lakeside", "seashore", "coast", "sandbar", "coral reef")) {
            out.add("جبل"); out.add("بحر"); out.add("شاطئ"); out.add("طبيعة"); out.add("طبيعه");
        }
        if (hasAny(l, "daisy", "rose", "sunflower", "flower", "pot", "park", "garden")) {
            out.add("ورد"); out.add("زهرة"); out.add("زهره"); out.add("حديقة"); out.add("حديقه"); out.add("طبيعة");
        }
        if (hasAny(l, "watch", "wristwatch", "sunglasses", "glasses", "suit", "groom", "gown", "abaya", "ring", "necklace", "shoe", "sandal", "backpack", "handbag")) {
            out.add("ملابس"); out.add("ساعة"); out.add("ساعه"); out.add("نظارة"); out.add("نظاره"); out.add("شخص");
        }
    }

    private static boolean hasAny(String hay, String... keys) {
        for (String k : keys) {
            if (hay.contains(k)) return true;
        }
        return false;
    }
}
