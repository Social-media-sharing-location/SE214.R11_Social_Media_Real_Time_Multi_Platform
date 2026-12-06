package com.socialapp.recommendation.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Arrays;
import java.util.stream.Collectors;

/** Stores an embedding as comma-separated text: portable across PostgreSQL and the H2 used in tests. */
@Converter
public class VectorConverter implements AttributeConverter<double[], String> {

    @Override
    public String convertToDatabaseColumn(double[] vector) {
        return vector == null ? null
                : Arrays.stream(vector).mapToObj(Double::toString).collect(Collectors.joining(","));
    }

    @Override
    public double[] convertToEntityAttribute(String text) {
        return text == null || text.isBlank() ? null
                : Arrays.stream(text.split(",")).mapToDouble(Double::parseDouble).toArray();
    }
}
