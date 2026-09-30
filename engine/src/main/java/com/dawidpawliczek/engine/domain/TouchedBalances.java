package com.dawidpawliczek.engine.domain;

import com.dawidpawliczek.contracts.Asset;
import java.util.ArrayList;
import java.util.List;

public final class TouchedBalances {

    public record Touched(long userId, Asset asset) {}

    private final List<Touched> touched = new ArrayList<>(4);

    void add(long userId, Asset asset) {
        var entry = new Touched(userId, asset);
        if (!touched.contains(entry)) touched.add(entry);
    }

    public List<Touched> list() {
        return touched;
    }
}
