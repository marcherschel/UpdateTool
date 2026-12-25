package updatetool.common;

import java.util.Map;
import java.util.TreeMap;

/**
 * Minimum number of IMDB votes a rating needs before UpdateTool uses it (environment variable MIN_VOTES).
 *
 * <pre>
 * MIN_VOTES=1000          every library: at least 1000 votes
 * MIN_VOTES=1000;3:100;6:0 every library 1000, library 3 100, library 6 no minimum
 * MIN_VOTES=3:100         only library 3: at least 100 votes, all others no minimum
 * </pre>
 *
 * Entries are separated by ';'. A plain number is the default for all libraries, {@code <library id>:<votes>}
 * overrides it for one library. Without a default, libraries that are not listed have no minimum.
 */
public final class MinVotes {
    public static final MinVotes NONE = new MinVotes(0, Map.of());

    private final long defaultVotes;
    private final Map<Long, Long> perLibrary;

    private MinVotes(long defaultVotes, Map<Long, Long> perLibrary) {
        this.defaultVotes = defaultVotes;
        this.perLibrary = perLibrary;
    }

    /** Parses the value of MIN_VOTES; null or blank means no minimum anywhere. */
    public static MinVotes parse(String value) {
        if(value == null || value.isBlank())
            return NONE;
        Long defaultVotes = null;
        var perLibrary = new TreeMap<Long, Long>();
        for(String entry : value.split(";")) {
            entry = entry.trim();
            if(entry.isEmpty())
                continue;
            String[] parts = entry.split(":", -1);
            if(parts.length == 1) {
                if(defaultVotes != null)
                    throw new IllegalArgumentException("more than one default value: " + value);
                defaultVotes = number(parts[0], entry);
            } else if(parts.length == 2) {
                if(perLibrary.put(number(parts[0], entry), number(parts[1], entry)) != null)
                    throw new IllegalArgumentException("library listed twice: " + entry);
            } else {
                throw new IllegalArgumentException("expected <votes> or <library id>:<votes>, got: " + entry);
            }
        }
        return new MinVotes(defaultVotes == null ? 0 : defaultVotes, Map.copyOf(perLibrary));
    }

    private static long number(String s, String entry) {
        try {
            long n = Long.parseLong(s.trim());
            if(n < 0)
                throw new IllegalArgumentException("negative number in: " + entry);
            return n;
        } catch(NumberFormatException e) {
            throw new IllegalArgumentException("not a number in: " + entry);
        }
    }

    /** The minimum number of votes for items of this library; 0 means no minimum. */
    public long forLibrary(long libraryId) {
        return perLibrary.getOrDefault(libraryId, defaultVotes);
    }

    public boolean isEnabled() {
        return defaultVotes > 0 || perLibrary.values().stream().anyMatch(v -> v > 0);
    }

    @Override
    public String toString() {
        return "default=" + defaultVotes + (perLibrary.isEmpty() ? "" : ", libraries=" + new TreeMap<>(perLibrary));
    }
}
