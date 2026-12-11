package jp.hexcel.core.layout;

import java.util.List;

/**
 * Result of reading saved layouts. {@code layouts} holds every entry that could be read and
 * validated; {@code problems} lists human-readable (Japanese) reasons for entries or the whole
 * file that could not be used. A load never throws: an unreadable or invalid store yields no
 * layouts plus at least one problem, and callers fall back to existing view settings.
 */
public record LayoutLoad(List<SavedLayout> layouts, List<String> problems) {

    public LayoutLoad {
        layouts = List.copyOf(layouts);
        problems = List.copyOf(problems);
    }

    public static LayoutLoad empty() {
        return new LayoutLoad(List.of(), List.of());
    }
}
