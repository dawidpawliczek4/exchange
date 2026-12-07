package com.dawidpawliczek.engine.application;

public record CheckpointResult(long journalPosition, int bytes, long millis) {}
