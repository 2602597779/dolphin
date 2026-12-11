package com.dolphin.ticket.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.ai.vectorstore.filter.Filter;

import java.util.Collection;

/**
 * Spring AI 过滤表达式 → Qdrant filter JSON。
 *
 * <p>映射规则:AND→must、OR→should、NOT/NE/NIN→must_not、
 * EQ/IN→match(value/any)、GT/GTE/LT/LTE→range。
 * 叶子条件统一包在 {@code must} 数组里,Qdrant 才认为它是一个合法 Filter。
 */
final class QdrantFilterConverter {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private QdrantFilterConverter() {
    }

    static ObjectNode toFilter(Filter.Expression expression) {
        return asFilter(expression);
    }

    private static ObjectNode asFilter(Filter.Operand operand) {
        if (operand instanceof Filter.Group group) {
            return asFilter(group.content());
        }
        if (!(operand instanceof Filter.Expression expression)) {
            throw new IllegalArgumentException("不支持的过滤操作数: " + operand);
        }
        ObjectNode filter = JSON.objectNode();
        switch (expression.type()) {
            case AND -> filter.set("must", children(expression.left(), expression.right()));
            case OR -> filter.set("should", children(expression.left(), expression.right()));
            case NOT -> filter.set("must_not", children(expression.left()));
            case EQ, NE, IN, NIN, GT, GTE, LT, LTE -> filter.set("must", children(expression));
            default -> throw new IllegalArgumentException("不支持的过滤操作: " + expression.type());
        }
        return filter;
    }

    private static ArrayNode children(Filter.Operand... operands) {
        ArrayNode array = JSON.arrayNode();
        for (Filter.Operand operand : operands) {
            if (operand == null) {
                continue;
            }
            if (operand instanceof Filter.Expression expression
                    && (expression.type() == Filter.ExpressionType.AND
                    || expression.type() == Filter.ExpressionType.OR
                    || expression.type() == Filter.ExpressionType.NOT)) {
                array.add(asFilter(expression));
            } else if (operand instanceof Filter.Expression expression) {
                array.add(condition(expression));
            } else {
                array.add(asFilter(operand));
            }
        }
        return array;
    }

    private static ObjectNode condition(Filter.Expression expression) {
        if (!(expression.left() instanceof Filter.Key key)) {
            throw new IllegalArgumentException("过滤条件左侧必须是字段名: " + expression.left());
        }
        if (!(expression.right() instanceof Filter.Value value)) {
            throw new IllegalArgumentException("过滤条件右侧必须是常量: " + expression.right());
        }
        ObjectNode node = JSON.objectNode();
        node.put("key", key.key());
        Object constant = value.value();
        switch (expression.type()) {
            case EQ -> node.set("match", matchValue(constant));
            case IN -> node.set("match", matchAny(constant));
            case GT -> node.set("range", range("gt", constant));
            case GTE -> node.set("range", range("gte", constant));
            case LT -> node.set("range", range("lt", constant));
            case LTE -> node.set("range", range("lte", constant));
            case NE, NIN -> {
                ObjectNode negated = JSON.objectNode();
                ObjectNode positive = JSON.objectNode();
                positive.put("key", key.key());
                positive.set("match", expression.type() == Filter.ExpressionType.NE
                        ? matchValue(constant) : matchAny(constant));
                negated.putArray("must_not").add(positive);
                return negated;
            }
            default -> throw new IllegalArgumentException("不支持的过滤操作: " + expression.type());
        }
        return node;
    }

    private static ObjectNode matchValue(Object value) {
        ObjectNode match = JSON.objectNode();
        match.set("value", toJson(value));
        return match;
    }

    private static ObjectNode matchAny(Object value) {
        ObjectNode match = JSON.objectNode();
        ArrayNode any = match.putArray("any");
        if (value instanceof Collection<?> collection) {
            collection.forEach(item -> any.add(toJson(item)));
        } else {
            any.add(toJson(value));
        }
        return match;
    }

    private static ObjectNode range(String operator, Object value) {
        ObjectNode range = JSON.objectNode();
        range.set(operator, toJson(value));
        return range;
    }

    private static JsonNode toJson(Object value) {
        if (value instanceof JsonNode node) {
            return node;
        }
        if (value instanceof Boolean bool) {
            return JSON.booleanNode(bool);
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short) {
            return JSON.numberNode(((Number) value).longValue());
        }
        if (value instanceof Float || value instanceof Double) {
            return JSON.numberNode(((Number) value).doubleValue());
        }
        return JSON.textNode(String.valueOf(value));
    }
}
