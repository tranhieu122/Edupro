package com.hieu.edurepo.dto;

/** day: ISO Monday=1 to Sunday=7, hour: 0..23. */
public record AuditHeatmapCell(int day, int hour, long count) {}
