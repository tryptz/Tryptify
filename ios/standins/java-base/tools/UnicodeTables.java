import java.util.ArrayList;
import java.util.List;

/**
 * Writes UnicodeTables.kt, the character data Kotlin/Native does not have:
 * the general category and the script of every code point, as Java has them.
 *
 *   java ios/standins/java-base/tools/UnicodeTables.java \
 *     > ios/standins/java-base/src/iosMain/kotlin/tf/tryptify/jvm/UnicodeTables.kt
 */
public class UnicodeTables {
    interface Of { int at(int cp); }

    static String runs(Of of, String[] code) {
        StringBuilder out = new StringBuilder();
        int start = 0, value = of.at(0);
        for (int cp = 1; cp <= 0x110000; cp++) {
            int next = cp == 0x110000 ? -1 : of.at(cp);
            if (next == value) continue;
            out.append(code[value]).append(Integer.toString(cp - start, 36));
            start = cp;
            value = next;
        }
        return out.toString();
    }

    static void print(String name, String data) {
        System.out.println("internal val " + name + ": String = buildString {");
        for (int i = 0; i < data.length(); i += 100) {
            System.out.println("    append(\"" + data.substring(i, Math.min(data.length(), i + 100)) + "\")");
        }
        System.out.println("}");
    }

    public static void main(String[] args) {
        // One capital a run (or a sign, past Z), then its length in base 36, small letters.
        String[] types = new String[31];
        String signs = "ABCDEFGHIJKLMNOPQRSTUVWXYZ*+-/=";
        for (int i = 0; i < types.length; i++) types[i] = signs.substring(i, i + 1);
        Character.UnicodeScript[] all = Character.UnicodeScript.values();
        String[] scripts = new String[all.length];
        for (int i = 0; i < all.length; i++) scripts[i] = "" + (char) ('A' + i / 26) + (char) ('A' + i % 26);

        System.out.println("package tf.tryptify.jvm");
        System.out.println();
        System.out.println("// Written by tools/UnicodeTables.java. Do not edit by hand.");
        System.out.println();
        System.out.println("/** Runs of code points from 0: a capital (or sign) for the general category, the length in base 36. */");
        print("CATEGORY_RUNS", runs(Character::getType, types));
        System.out.println();
        System.out.println("/** Runs of code points from 0: two capitals for the script's ordinal, the length in base 36. */");
        print("SCRIPT_RUNS", runs(cp -> Character.UnicodeScript.of(cp).ordinal(), scripts));
        // The names, in order, for Character.UnicodeScript (Character.kt).
        List<String> names = new ArrayList<>();
        for (Character.UnicodeScript s : all) names.add(s.name());
        System.err.println(String.join(", ", names));
    }
}
