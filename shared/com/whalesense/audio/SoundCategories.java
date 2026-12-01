// Yeapps code
package com.whalesense.audio;
import java.util.*;

public final class SoundCategories {
    public enum Group { PEOPLE, BIRDS, ANIMALS, OTHER }

    static Group audioSetGroup(int index) {
        if (index >= 98 && index <= 107 || index >= 111 && index <= 121) return Group.BIRDS;
        if (index >= 72 && index <= 136) return Group.ANIMALS;
        if (index >= 0 && index < 72 && index != 7 && (index < 27 || index > 37)) return Group.PEOPLE;
        return Group.OTHER;
    }
    public static final class Candidate {
        public final String label, key, detail, iconHint; public final int index; public final float score;
        public Candidate(String name, float score) {
            this.detail = name; this.key = key(name); this.label = display(name); this.index = key.hashCode();
            this.score = score; this.iconHint = name;
        }
        Candidate(String name, String scientificName, String group, float score) {
            this(name, scientificName, group, score, null);
        }
        Candidate(String name, String scientificName, String group, float score, String generalKey) {
            this.detail = name; this.key = generalKey == null ? "species:" + scientificName : generalKey; this.label = name;
            this.index = key.hashCode(); this.score = score; this.iconHint = "wildlife " + group;
        }
        public String radarLabel() {
            return score >= .60f && ("Crow".equalsIgnoreCase(detail) || "Caw".equalsIgnoreCase(detail))
                    ? "Crow" : label;
        }
    }
    private static boolean one(String value, String... names) { for (String n : names) if (value.equals(n)) return true; return false; }
    public static String key(String label) {
        String s = label.toLowerCase(Locale.US);
        if (one(s, "bird", "bird calls", "bird vocalization, bird call, bird song", "chirp, tweet", "squawk", "pigeon, dove", "coo", "crow", "caw", "owl", "hoot", "bird flight, flapping wings", "chicken, rooster", "cluck", "crowing, cock-a-doodle-doo", "turkey", "gobble", "duck", "quack", "goose", "honk")) return "bird";
        if (one(s, "dog", "bark", "yip", "howl", "bow-wow", "growling", "whimper (dog)")) return "dog";
        if (one(s, "clap", "clapping", "applause")) return "clap";
        if (one(s, "cat", "purr", "meow", "hiss", "caterwaul")) return "cat";
        if (s.equals("phone") || s.startsWith("telephone") || s.contains("ringtone") || s.startsWith("cellphone")) return "phone";
        if (one(s,"vehicle","motor vehicle (road)","car","engine","engine starting","idling","revving, acceleration","car passing by","motorcycle","bus","truck")) return "vehicle";
        if (s.equals("speech") || s.contains("speech,") || s.equals("conversation") || s.equals("narration, monologue")) return "speech";
        if (s.equals("music") || s.endsWith(" music") || one(s,"singing","a capella","vocal music","choir","humming")) return "music";
        return s;
    }
    public static String display(String label) { String k = key(label); return k.equals("bird") ? "Bird calls" : k.equals("dog") ? "Dog" : k.equals("cat") ? "Cat" : k.equals("clap") ? "Clapping" : k.equals("phone") ? "Phone" : k.equals("vehicle") ? "Vehicle" : k.equals("speech") ? "Speech" : k.equals("music") ? "Music" : label; }
    public static List<Candidate> candidates(List<String> labels, float[] scores) {
        LinkedHashMap<String,Candidate> byKey = new LinkedHashMap<>();
        for (int i = 0; i < labels.size(); i++) {
            if (scores[i] < .20f) continue;
            Candidate c = new Candidate(labels.get(i), scores[i]);
            if (!isSource(c)) continue;
            Candidate old = byKey.get(c.key);
            if (old == null || c.score > old.score) byKey.put(c.key, c);
        }
        if (byKey.containsKey("bird") || byKey.containsKey("dog") || byKey.containsKey("cat")) {
            for (String parent : new String[]{"animal", "domestic animals, pets", "wild animals", "fowl"}) byKey.remove(parent);
        }
        ArrayList<Candidate> ranked = new ArrayList<>(byKey.values()); ranked.sort((a,b) -> Float.compare(b.score, a.score));
        return new ArrayList<>(ranked.subList(0, Math.min(3, ranked.size())));
    }

    public static List<Candidate> confirmed(List<Candidate> current, List<Candidate> previous) {
        ArrayList<Candidate> result = new ArrayList<>();
        for (Candidate candidate : current) {
            if (!isSource(candidate)) continue;
            boolean repeated = false;
            for (Candidate recent : previous) {
                if (candidate.key.equals(recent.key) && recent.score >= .30f) repeated = true;
            }
            if (candidate.score >= .60f || (candidate.score >= .30f && repeated)) result.add(candidate);
        }
        return result;
    }

    public static Candidate dominant(List<Candidate> candidates) {
        if (candidates.isEmpty() || !isSource(candidates.get(0))) return null;
        Candidate best = candidates.get(0);
        float second = candidates.size() > 1 ? candidates.get(1).score : 0;
        return best.score >= .45f && best.score - second >= .10f ? best : null;
    }

    private static boolean isSource(Candidate candidate) {
        String key = candidate.key;
        return !key.equals("silence") && !key.equals("noise") && !key.startsWith("inside,")
                && !key.startsWith("outside,") && !key.startsWith("environmental noise");
    }
    public static String icon(String label) {
        String raw = label.toLowerCase(Locale.US);
        if (raw.equals("bus")) return "\uD83D\uDE8C";
        if (raw.equals("truck")) return "\uD83D\uDE9A";
        if (raw.contains("helicopter")) return "\uD83D\uDE81";
        if (raw.contains("aircraft") || raw.contains("airplane") || raw.contains("jet engine") || raw.contains("propeller")) return "\u2708";
        String s = key(label);
        if (s.equals("bird")) return "\uD83D\uDC26";
        if (s.startsWith("wildlife ")) {
            String group = s.substring("wildlife ".length());
            if (group.startsWith("bird") || group.equals("aves")) return "\uD83D\uDC26";
            if (group.startsWith("amphib")) return "\uD83D\uDC38";
            if (group.startsWith("mammal")) return "\uD83D\uDC3E";
            if (group.startsWith("insect")) return "\uD83D\uDC1B";
            return "\uD83D\uDC3E";
        }
        if (s.startsWith("amphibian") || s.equals("frog")) return "\uD83D\uDC38";
        if (s.startsWith("mammal")) return "\uD83D\uDC3E";
        if (s.equals("clap")) return "\uD83D\uDC4F";
        if (s.equals("dog")) return "\uD83D\uDC15";
        if (s.equals("cat")) return "\uD83D\uDC08";
        if (s.equals("phone")) return "\uD83D\uDCF1";
        if (s.contains("vehicle") || s.contains("engine") || s.startsWith("car") || s.contains("motorcycle")) return "\uD83D\uDE97";
        if (s.contains("speech") || s.contains("voice") || s.contains("laughter")) return "\uD83D\uDDE3";
        if (s.contains("music") || s.contains("sing") || s.contains("piano")) return "\u266B";
        if (s.contains("alarm") || s.contains("siren") || s.contains("buzzer")) return "\uD83D\uDEA8";
        if (s.contains("insect") || s.contains("cricket") || s.startsWith("bee,") || s.contains("mosquito")) return "\uD83D\uDC1B";
        if (s.contains("water") || s.contains("rain")) return "\uD83D\uDCA7";
        return "\u266A";
    }
}
