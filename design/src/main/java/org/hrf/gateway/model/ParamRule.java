package org.hrf.gateway.model;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Lightweight parameter validation rule: required flag, JSON type and a small
 * schema (pattern, length, numeric range, allowed values).
 */
public class ParamRule {

    private boolean required;
    /** Optional JSON type: string, integer, number, boolean, object, array. */
    private String type;
    private String pattern;
    private Integer minLength;
    private Integer maxLength;
    private Double min;
    private Double max;
    private Set<String> allowedValues = new LinkedHashSet<String>();

    public boolean isRequired() {
        return required;
    }

    public ParamRule setRequired(boolean required) {
        this.required = required;
        return this;
    }

    public String getType() {
        return type;
    }

    public ParamRule setType(String type) {
        this.type = type;
        return this;
    }

    public String getPattern() {
        return pattern;
    }

    public ParamRule setPattern(String pattern) {
        this.pattern = pattern;
        return this;
    }

    public Integer getMinLength() {
        return minLength;
    }

    public ParamRule setMinLength(Integer minLength) {
        this.minLength = minLength;
        return this;
    }

    public Integer getMaxLength() {
        return maxLength;
    }

    public ParamRule setMaxLength(Integer maxLength) {
        this.maxLength = maxLength;
        return this;
    }

    public Double getMin() {
        return min;
    }

    public ParamRule setMin(Double min) {
        this.min = min;
        return this;
    }

    public Double getMax() {
        return max;
    }

    public ParamRule setMax(Double max) {
        this.max = max;
        return this;
    }

    public Set<String> getAllowedValues() {
        return allowedValues;
    }

    public ParamRule setAllowedValues(Set<String> allowedValues) {
        this.allowedValues = allowedValues == null ? new LinkedHashSet<String>() : new LinkedHashSet<String>(allowedValues);
        return this;
    }
}
