package org.hrf.gateway.model;

/**
 * Metadata for one Java method parameter discovered from a @MappingApi target.
 */
public class ParamDefinition {

    private final String name;
    private final int index;
    private final Class<?> type;

    public ParamDefinition(String name, int index, Class<?> type) {
        this.name = name;
        this.index = index;
        this.type = type;
    }

    public String getName() {
        return name;
    }

    public int getIndex() {
        return index;
    }

    public Class<?> getType() {
        return type;
    }
}
