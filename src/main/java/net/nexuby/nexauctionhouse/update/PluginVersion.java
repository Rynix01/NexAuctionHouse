package net.nexuby.nexauctionhouse.update;

import java.util.Arrays;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A version such as 1.10.2 or 2.0.0-beta, compared number by number. */
public record PluginVersion(String text, int[] numbers, boolean preRelease) implements Comparable<PluginVersion> {

    private static final Pattern FORMAT = Pattern.compile("[vV]?(\\d{1,6}(?:\\.\\d{1,6}){0,4})([-+ ][\\w.+ -]{1,24})?");

    public static Optional<PluginVersion> parse(String text) {
        if (text == null) return Optional.empty();
        Matcher matcher = FORMAT.matcher(text.trim());
        if (!matcher.matches()) return Optional.empty();
        int[] numbers = Arrays.stream(matcher.group(1).split("\\.")).mapToInt(Integer::parseInt).toArray();
        String suffix = matcher.group(2);
        return Optional.of(new PluginVersion(matcher.group().trim(), numbers, suffix != null && suffix.startsWith("-")));
    }

    @Override
    public int compareTo(PluginVersion other) {
        for (int i = 0; i < Math.max(numbers.length, other.numbers.length); i++) {
            int difference = Integer.compare(i < numbers.length ? numbers[i] : 0,
                    i < other.numbers.length ? other.numbers[i] : 0);
            if (difference != 0) return difference;
        }
        // 2.0.0-beta comes before 2.0.0
        return Boolean.compare(other.preRelease, preRelease);
    }

    public boolean isNewerThan(PluginVersion other) {
        return compareTo(other) > 0;
    }

    @Override
    public String toString() {
        return text;
    }
}
