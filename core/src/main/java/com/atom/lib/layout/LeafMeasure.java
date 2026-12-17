package com.atom.lib.layout;

@FunctionalInterface
public interface LeafMeasure {
    MeasuredSize measure(Constraints constraints);

    /** Opt into equality checks in addition to the node revision. Use immutable value objects. */
    interface ByValue extends LeafMeasure {}
}
