package ru.nstu.labs.core.structure;

public record TableResult<V>(V value, boolean found, int probesCount, int[] visitedIndices) {}
