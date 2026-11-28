// Yeapps code
import com.whalesense.OfflineClassifier;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

public final class SidecarCheck {
    public static void main(String[] args) throws Exception {
        byte[] data = Files.readAllBytes(Paths.get(args[0]));
        Method read = OfflineClassifier.class.getDeclaredMethod("readHead", InputStream.class);
        read.setAccessible(true);
        List<?> rows = (List<?>) read.invoke(null, new ByteArrayInputStream(data));
        if (rows.size() != 1) throw new AssertionError("Unexpected label count");
        Object row = rows.get(0);
        Method score = row.getClass().getDeclaredMethod("score", float[].class);
        score.setAccessible(true);
        float[] prototype = new float[OfflineClassifier.FEATURE_COUNT];
        prototype[0] = .85f;
        float positive = (Float) score.invoke(row, (Object) prototype);
        prototype[0] = .15f;
        float negative = (Float) score.invoke(row, (Object) prototype);
        if (positive <= .5f || negative >= .5f) throw new AssertionError("Classifier order reversed");

        byte[] wrongHash = data.clone();
        wrongHash[4] ^= 1;
        expectInvalid(read, wrongHash);
        expectInvalid(read, Arrays.copyOf(data, data.length - 1));
        expectInvalid(read, Arrays.copyOf(data, data.length + 1));
        System.out.println("PASS trainer and Android loader agree; wrong digest, truncation, and extra bytes rejected.");
    }

    private static void expectInvalid(Method read, byte[] malformed) throws Exception {
        try {
            read.invoke(null, new ByteArrayInputStream(malformed));
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof IOException) return;
            throw error;
        }
        throw new AssertionError("Invalid head was accepted");
    }
}
