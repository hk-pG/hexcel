package jp.hexcel.core.layout;

import java.util.List;
import java.util.Properties;

/** Converts saved layouts to settings properties. */
final class LayoutProperties {

    static final String VERSION_KEY = "version";
    static final String COUNT_KEY = "layout.count";
    static final String LAYOUT_PREFIX = "layout.";
    static final String NAME_SUFFIX = ".name.";

    private LayoutProperties() {}

    static Properties write(List<SavedLayout> layouts) {
        Properties props = new Properties();
        props.setProperty(VERSION_KEY, Integer.toString(LayoutStore.FORMAT_VERSION));
        props.setProperty(COUNT_KEY, Integer.toString(layouts.size()));
        for (int n = 0; n < layouts.size(); n++) {
            SavedLayout layout = layouts.get(n);
            String prefix = LAYOUT_PREFIX + n;
            props.setProperty(prefix + ".key", layout.key());
            props.setProperty(prefix + ".width", Integer.toString(layout.width()));
            LayoutFieldProperties.write(props, prefix, layout.fields());
            for (var entry : layout.names().entrySet()) {
                props.setProperty(prefix + NAME_SUFFIX + entry.getKey(), entry.getValue());
            }
        }
        return props;
    }

}
