package jp.hexcel.core.layout;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** Version 2 export fields and version 3 named ranges have the same lossless field encoding. */
final class LayoutFieldProperties {
    private LayoutFieldProperties() {}

    static List<LayoutField> read(Properties props, String prefix, int width, int version) {
        if (version == 1) return List.of();
        String group = prefix + (version == 2 ? ".field." : ".range.");
        int count = readNumber(props, group + "count");
        if (count < 0 || count > width) throw new IllegalArgumentException("項目数が不正です: " + count);
        List<LayoutField> fields = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String field = group + i;
            fields.add(new LayoutField(required(props, field + ".name"),
                    readNumber(props, field + ".start"), readNumber(props, field + ".length"),
                    LayoutField.Type.valueOf(required(props, field + ".type")),
                    readNumber(props, field + ".digits"), readNumber(props, field + ".scale")));
        }
        // Version 2 reserved only the record number. A field named 行種別 remains valid.
        if (version == 2) LayoutField.validateHeaders(fields, List.of(LayoutField.RECORD_HEADER));
        return fields;
    }

    private static int readNumber(Properties props, String key) {
        try {
            return Integer.parseInt(required(props, key).strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " が不正です", e);
        }
    }

    private static String required(Properties props, String key) {
        String value = props.getProperty(key);
        if (value == null) throw new IllegalArgumentException(key + " がありません");
        return value;
    }

    static void write(Properties props, String prefix, List<LayoutField> fields) {
        props.setProperty(prefix + ".range.count", Integer.toString(fields.size()));
        for (int i = 0; i < fields.size(); i++) {
            LayoutField field = fields.get(i);
            String key = prefix + ".range." + i;
            props.setProperty(key + ".name", field.name());
            props.setProperty(key + ".start", Integer.toString(field.start()));
            props.setProperty(key + ".length", Integer.toString(field.length()));
            props.setProperty(key + ".type", field.type().name());
            props.setProperty(key + ".digits", Integer.toString(field.digits()));
            props.setProperty(key + ".scale", Integer.toString(field.scale()));
        }
    }
}
