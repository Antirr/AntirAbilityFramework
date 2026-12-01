package me.antir.abilityframework.builtin.ability3.data.link;

import java.util.List;

/** Thrown when an ability asset fails its link pass; carries all collected errors. */
public class LinkException extends RuntimeException
{
    private final List<String> errors;

    public LinkException(String assetId, List<String> errors)
    {
        super("failed to link ability '" + assetId + "': " + String.join("; ", errors));
        this.errors = errors;
    }

    public List<String> errors() {
        return errors;
    }
}
