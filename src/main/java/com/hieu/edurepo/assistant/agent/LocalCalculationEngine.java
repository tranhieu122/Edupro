package com.hieu.edurepo.assistant.agent;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, safe local arithmetic and statistical computation engine for EduRepo Agent 6.0.
 *
 * <p>Never uses {@code eval}, Nashorn, GraalJS, or dynamic script engines.
 * Uses a bounded recursive-descent {@link BigDecimal} expression parser with strict
 * recursion depth, token count, exponent range, overflow, and division-by-zero guards.</p>
 */
@Component
public class LocalCalculationEngine {

    private static final MathContext MC = new MathContext(16, RoundingMode.HALF_UP);
    private static final int MAX_EXPRESSION_LENGTH = 240;
    private static final int MAX_RECURSION_DEPTH = 24;
    private static final int MAX_EXPONENT_ABS = 100;
    private static final int MAX_STATS_ITEMS = 500;
    private static final BigDecimal MAX_MAGNITUDE = new BigDecimal("1E100");
    private static final Pattern PERCENT_OF = Pattern.compile(
            "(?i)^\\s*(-?\\d+(?:[.,]\\d+)?)\\s*%\\s*(?:cua|của|of)\\s*(-?\\d+(?:[.,]\\d+)?)\\s*$");

    public record CalcResult(boolean ok, BigDecimal value, String formatted, String summaryMarkdown, String errorCode, String errorMessage) {
        public static CalcResult success(BigDecimal value, String summaryMarkdown) {
            BigDecimal clean = value.stripTrailingZeros();
            if (clean.scale() < 0) {
                clean = clean.setScale(0, RoundingMode.HALF_UP);
            }
            return new CalcResult(true, clean, clean.toPlainString(), summaryMarkdown, null, null);
        }

        public static CalcResult fail(String code, String message) {
            return new CalcResult(false, null, null, null, code, message);
        }
    }

    public record StatsResult(
            boolean ok,
            int count,
            BigDecimal sum,
            BigDecimal mean,
            BigDecimal median,
            BigDecimal min,
            BigDecimal max,
            BigDecimal variance,
            BigDecimal stdDev,
            String errorCode,
            String errorMessage
    ) {}

    public record WeightedGrade(String label, double score, double weight) {}

    /**
     * Evaluates an arithmetic expression supporting {@code + - * / % ^ ( )}, Vietnamese operator words,
     * and {@code x% của y} with zero dynamic code execution.
     */
    public CalcResult evaluateExpression(String rawExpression) {
        if (rawExpression == null || rawExpression.isBlank()) {
            return CalcResult.fail("EMPTY_EXPRESSION", "Biểu thức tính toán đang trống.");
        }
        String normalized = rawExpression.strip()
                .replaceAll("[?？!！]+$", "")
                .replaceFirst("(?iu)^(?:tính|hãy tính|tinh|hay tinh|calculate|compute|ket qua|kết quả)\\s+", "")
                .replaceFirst("(?iu)\\s*(?:bằng bao nhiêu|bang bao nhieu|là bao nhiêu|la bao nhieu|bằng mấy|bang may|là mấy|la may)$", "")
                .strip();
        if (normalized.endsWith("=")) {
            normalized = normalized.substring(0, normalized.length() - 1).strip();
        }
        if (normalized.isBlank() || normalized.length() > MAX_EXPRESSION_LENGTH) {
            return CalcResult.fail("EXPRESSION_TOO_LONG", "Biểu thức tính toán rỗng hoặc vượt quá 240 ký tự.");
        }

        Matcher pct = PERCENT_OF.matcher(normalized);
        if (pct.matches()) {
            try {
                BigDecimal p = new BigDecimal(pct.group(1).replace(',', '.'));
                BigDecimal base = new BigDecimal(pct.group(2).replace(',', '.'));
                BigDecimal res = p.multiply(base, MC).divide(BigDecimal.valueOf(100), MC);
                return CalcResult.success(res, "**" + pct.group(1) + "% của " + pct.group(2) + " = " + formatPlain(res) + "**");
            } catch (Exception ex) {
                return CalcResult.fail("INVALID_NUMBER", "Không thể đọc số trong phép tính phần trăm.");
            }
        }

        // Normalize Vietnamese/Unicode operators into standard ASCII operators
        String expr = normalized
                .replace('×', '*').replace('÷', '/').replace('−', '-').replace('–', '-')
                .replaceAll("(?iu)\\bcộng\\b|\\bcong\\b", "+")
                .replaceAll("(?iu)\\btrừ\\b|\\btru\\b", "-")
                .replaceAll("(?iu)\\bnhân\\b|\\bnhan\\b", "*")
                .replaceAll("(?iu)\\bchia\\b", "/")
                .replaceAll("(?i)(?<=\\d)\\s*x\\s*(?=\\d|\\()", " * ")
                .replaceAll("(?<=\\d),(?=\\d)", ".");

        // Whitelist characters strictly — NO letters, quotes, semicolons, brackets, or code tokens
        if (!expr.matches("[0-9.+\\-*/%^()\\s]+")) {
            return CalcResult.fail("UNSUPPORTED_TOKENS",
                    "Biểu thức chứa ký tự không hợp lệ cho máy tính số học an toàn.");
        }

        try {
            Parser parser = new Parser(expr);
            BigDecimal result = parser.parseExpression(0);
            parser.expectEnd();
            if (result.abs().compareTo(MAX_MAGNITUDE) > 0) {
                return CalcResult.fail("NUMERIC_OVERFLOW", "Kết quả vượt giới hạn an toàn (|x| > 10^100).");
            }
            String formatted = formatPlain(result);
            return CalcResult.success(result, "Kết quả của `" + normalized + "` là **" + formatted + "**.");
        } catch (ArithmeticException ae) {
            String code = ae.getMessage() != null && ae.getMessage().contains("OVERFLOW")
                    ? "NUMERIC_OVERFLOW" : "DIVISION_BY_ZERO";
            String msg = "NUMERIC_OVERFLOW".equals(code)
                    ? "Kết quả phép tính vượt giới hạn số học an toàn."
                    : "Không thể chia cho 0 hoặc chia lấy dư cho 0.";
            return CalcResult.fail(code, msg);
        } catch (IllegalArgumentException iae) {
            return CalcResult.fail("SYNTAX_ERROR", iae.getMessage());
        }
    }

    /** Computes exact descriptive statistics (count, sum, mean, median, min, max, population variance & stddev). */
    public StatsResult computeStatistics(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return new StatsResult(false, 0, null, null, null, null, null, null, null,
                    "EMPTY_SERIES", "Danh sách số liệu thống kê đang rỗng.");
        }
        if (values.size() > MAX_STATS_ITEMS) {
            return new StatsResult(false, values.size(), null, null, null, null, null, null, null,
                    "SERIES_TOO_LARGE", "Danh sách số liệu vượt quá giới hạn " + MAX_STATS_ITEMS + " giá trị.");
        }
        List<BigDecimal> sorted = new ArrayList<>(values.size());
        for (Double d : values) {
            if (d == null || !Double.isFinite(d)) {
                return new StatsResult(false, 0, null, null, null, null, null, null, null,
                        "INVALID_VALUE", "Danh sách chứa giá trị không phải số hữu hạn.");
            }
            sorted.add(BigDecimal.valueOf(d));
        }
        Collections.sort(sorted);

        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal v : sorted) {
            sum = sum.add(v, MC);
        }
        int n = sorted.size();
        BigDecimal mean = sum.divide(BigDecimal.valueOf(n), MC);
        BigDecimal median;
        if (n % 2 == 1) {
            median = sorted.get(n / 2);
        } else {
            median = sorted.get(n / 2 - 1).add(sorted.get(n / 2), MC).divide(BigDecimal.valueOf(2), MC);
        }
        BigDecimal min = sorted.getFirst();
        BigDecimal max = sorted.getLast();

        BigDecimal sumSq = BigDecimal.ZERO;
        for (BigDecimal v : sorted) {
            BigDecimal diff = v.subtract(mean, MC);
            sumSq = sumSq.add(diff.multiply(diff, MC), MC);
        }
        BigDecimal variance = sumSq.divide(BigDecimal.valueOf(n), MC);
        BigDecimal stdDev = BigDecimal.valueOf(Math.sqrt(variance.doubleValue())).round(new MathContext(8, RoundingMode.HALF_UP));

        return new StatsResult(true, n, round4(sum), round4(mean), round4(median),
                round4(min), round4(max), round4(variance), round4(stdDev), null, null);
    }

    /** Computes deterministic weighted average / GPA. */
    public CalcResult computeWeightedAverage(List<WeightedGrade> grades) {
        if (grades == null || grades.isEmpty()) {
            return CalcResult.fail("EMPTY_GRADES", "Chưa có danh sách điểm và trọng số để tính trung bình.");
        }
        if (grades.size() > 100) {
            return CalcResult.fail("TOO_MANY_ITEMS", "Số môn/thành phần vượt giới hạn 100.");
        }
        BigDecimal weightedSum = BigDecimal.ZERO;
        BigDecimal totalWeight = BigDecimal.ZERO;
        for (WeightedGrade g : grades) {
            if (!Double.isFinite(g.score()) || !Double.isFinite(g.weight()) || g.weight() <= 0) {
                return CalcResult.fail("INVALID_WEIGHT", "Điểm hoặc tín chỉ/trọng số không hợp lệ (trọng số phải > 0).");
            }
            BigDecimal s = BigDecimal.valueOf(g.score());
            BigDecimal w = BigDecimal.valueOf(g.weight());
            weightedSum = weightedSum.add(s.multiply(w, MC), MC);
            totalWeight = totalWeight.add(w, MC);
        }
        if (totalWeight.signum() <= 0) {
            return CalcResult.fail("ZERO_WEIGHT", "Tổng trọng số phải lớn hơn 0.");
        }
        BigDecimal avg = weightedSum.divide(totalWeight, MC).setScale(2, RoundingMode.HALF_UP);
        return CalcResult.success(avg, "Điểm trung bình có trọng số (GPA): **" + avg.toPlainString()
                + "** (tổng trọng số/tín chỉ: " + formatPlain(totalWeight) + ").");
    }

    /** Computes percentage change between two values safely. */
    public CalcResult percentageChange(double from, double to) {
        if (!Double.isFinite(from) || !Double.isFinite(to)) {
            return CalcResult.fail("INVALID_NUMBER", "Giá trị đầu vào không hợp lệ.");
        }
        if (from == 0.0) {
            return CalcResult.fail("DIVISION_BY_ZERO", "Không thể tính % thay đổi khi giá trị gốc bằng 0.");
        }
        BigDecimal pct = BigDecimal.valueOf(to - from)
                .multiply(BigDecimal.valueOf(100), MC)
                .divide(BigDecimal.valueOf(from), MC)
                .setScale(2, RoundingMode.HALF_UP);
        return CalcResult.success(pct, "Mức thay đổi: **" + (pct.signum() > 0 ? "+" : "") + pct.toPlainString() + "%**.");
    }

    private static BigDecimal round4(BigDecimal v) {
        return v.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    public static String formatPlain(BigDecimal value) {
        if (value == null) return "0";
        BigDecimal rounded = value.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        if (rounded.scale() < 0) {
            rounded = rounded.setScale(0, RoundingMode.HALF_UP);
        }
        return rounded.toPlainString();
    }

    private static final class Parser {
        private final String input;
        private int pos = 0;

        Parser(String input) {
            this.input = input;
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        void expectEnd() {
            skipWhitespace();
            if (pos < input.length()) {
                throw new IllegalArgumentException("Cú pháp biểu thức không hợp lệ gần ký tự `" + input.charAt(pos) + "`.");
            }
        }

        BigDecimal parseExpression(int depth) {
            if (depth > MAX_RECURSION_DEPTH) {
                throw new IllegalArgumentException("Biểu thức lồng ngoặc quá sâu (tối đa " + MAX_RECURSION_DEPTH + " tầng).");
            }
            BigDecimal left = parseTerm(depth + 1);
            while (true) {
                skipWhitespace();
                if (pos >= input.length()) break;
                char op = input.charAt(pos);
                if (op == '+' || op == '-') {
                    pos++;
                    BigDecimal right = parseTerm(depth + 1);
                    left = (op == '+') ? left.add(right, MC) : left.subtract(right, MC);
                    guardMagnitude(left);
                } else {
                    break;
                }
            }
            return left;
        }

        private BigDecimal parseTerm(int depth) {
            BigDecimal left = parsePower(depth + 1);
            while (true) {
                skipWhitespace();
                if (pos >= input.length()) break;
                char op = input.charAt(pos);
                if (op == '*' || op == '/' || op == '%') {
                    pos++;
                    BigDecimal right = parsePower(depth + 1);
                    if (op == '*') {
                        left = left.multiply(right, MC);
                    } else if (op == '/') {
                        if (right.signum() == 0) throw new ArithmeticException("DIV_ZERO");
                        left = left.divide(right, MC);
                    } else {
                        if (right.signum() == 0) throw new ArithmeticException("MOD_ZERO");
                        left = left.remainder(right, MC);
                    }
                    guardMagnitude(left);
                } else {
                    break;
                }
            }
            return left;
        }

        private BigDecimal parsePower(int depth) {
            BigDecimal base = parseUnary(depth + 1);
            skipWhitespace();
            if (pos < input.length() && input.charAt(pos) == '^') {
                pos++;
                BigDecimal exp = parsePower(depth + 1);
                if (exp.abs().compareTo(BigDecimal.valueOf(MAX_EXPONENT_ABS)) > 0) {
                    throw new ArithmeticException("OVERFLOW_EXPONENT");
                }
                int intExp;
                try {
                    intExp = exp.intValueExact();
                } catch (ArithmeticException ex) {
                    double d = Math.pow(base.doubleValue(), exp.doubleValue());
                    if (!Double.isFinite(d)) throw new ArithmeticException("OVERFLOW_POW");
                    BigDecimal res = BigDecimal.valueOf(d);
                    guardMagnitude(res);
                    return res;
                }
                if (intExp < 0) {
                    if (base.signum() == 0) throw new ArithmeticException("DIV_ZERO");
                    BigDecimal denom = base.pow(-intExp, MC);
                    return BigDecimal.ONE.divide(denom, MC);
                }
                BigDecimal res = base.pow(intExp, MC);
                guardMagnitude(res);
                return res;
            }
            return base;
        }

        private BigDecimal parseUnary(int depth) {
            skipWhitespace();
            if (pos < input.length()) {
                char c = input.charAt(pos);
                if (c == '+') {
                    pos++;
                    return parseUnary(depth + 1);
                }
                if (c == '-') {
                    pos++;
                    return parseUnary(depth + 1).negate();
                }
            }
            return parsePrimary(depth + 1);
        }

        private BigDecimal parsePrimary(int depth) {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new IllegalArgumentException("Biểu thức kết thúc bất ngờ.");
            }
            char c = input.charAt(pos);
            if (c == '(') {
                pos++;
                BigDecimal val = parseExpression(depth + 1);
                skipWhitespace();
                if (pos >= input.length() || input.charAt(pos) != ')') {
                    throw new IllegalArgumentException("Thiếu dấu đóng ngoặc `)`.");
                }
                pos++;
                return val;
            }
            int start = pos;
            boolean seenDot = false;
            while (pos < input.length()) {
                char ch = input.charAt(pos);
                if (Character.isDigit(ch)) {
                    pos++;
                } else if (ch == '.' && !seenDot) {
                    seenDot = true;
                    pos++;
                } else {
                    break;
                }
            }
            if (start == pos) {
                throw new IllegalArgumentException("Cần số hợp lệ gần vị trí " + pos + ".");
            }
            BigDecimal number = new BigDecimal(input.substring(start, pos));
            // Support trailing percentage literal e.g. 15% = 0.15 when followed by operator or end
            skipWhitespace();
            if (pos < input.length() && input.charAt(pos) == '%') {
                int next = pos + 1;
                while (next < input.length() && Character.isWhitespace(input.charAt(next))) next++;
                // Treat `%` as percent sign only if NOT followed by another number or `(` (otherwise modulo)
                if (next >= input.length() || (!Character.isDigit(input.charAt(next)) && input.charAt(next) != '(' && input.charAt(next) != '.')) {
                    pos++;
                    number = number.divide(BigDecimal.valueOf(100), MC);
                }
            }
            return number;
        }

        private static void guardMagnitude(BigDecimal val) {
            if (val.abs().compareTo(MAX_MAGNITUDE) > 0) {
                throw new ArithmeticException("OVERFLOW");
            }
        }
    }
}
