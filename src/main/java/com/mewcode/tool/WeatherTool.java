package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 通过 Open-Meteo 查询城市的实时天气信息。 */
final class WeatherTool implements Tool {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final String GEOCODING_ENDPOINT = "https://geocoding-api.open-meteo.com/v1/search";
    private static final String FORECAST_ENDPOINT = "https://api.open-meteo.com/v1/forecast";

    private final HttpRequester requester;

    WeatherTool() {
        this(new JdkHttpRequester());
    }

    WeatherTool(HttpRequester requester) {
        this.requester = requester;
    }

    @Override
    public String name() {
        return "weather";
    }

    @Override
    public String description() {
        return "查询指定城市的实时天气信息。需要访问 Open-Meteo 公共天气服务。";
    }

    @Override
    public Map<String, Object> schema() {
        return ToolSupport.objectSchema(Map.of("city", "要查询天气的城市，例如：北京"), List.of("city"));
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            String city = ToolSupport.requiredText(arguments, "city").strip();
            Location location = geocode(city);
            JsonNode current = currentWeather(location);
            if (current.isMissingNode() || current.isNull()) {
                return ToolExecutionResult.error("天气服务未返回实时观测数据：" + city);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("city", location.name());
            result.put("country", location.country());
            result.put("latitude", location.latitude());
            result.put("longitude", location.longitude());
            result.put("observed_at", current.path("time").asText());
            result.put("timezone", current.path("timezone_abbreviation").asText());
            result.put("condition", weatherCodeDescription(current.path("weather_code").asInt()));
            result.put("temperature_celsius", current.path("temperature_2m").asDouble());
            result.put("apparent_temperature_celsius", current.path("apparent_temperature").asDouble());
            result.put("relative_humidity_percent", current.path("relative_humidity_2m").asInt());
            result.put("precipitation_mm", current.path("precipitation").asDouble());
            result.put("wind_speed_kmh", current.path("wind_speed_10m").asDouble());
            return ToolExecutionResult.ok(ToolSupport.JSON.writeValueAsString(result));
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return ToolExecutionResult.error("实时天气查询被中断");
        } catch (IOException exception) {
            return ToolExecutionResult.error("实时天气查询失败：" + safeMessage(exception));
        } catch (Exception exception) {
            return ToolExecutionResult.error("实时天气解析失败：" + safeMessage(exception));
        }
    }

    private Location geocode(String city) throws IOException, InterruptedException {
        String encodedCity = URLEncoder.encode(city, StandardCharsets.UTF_8);
        JsonNode response = response(requester.get(URI.create(
                GEOCODING_ENDPOINT + "?name=" + encodedCity + "&count=1&language=zh&format=json")));
        JsonNode result = response.path("results").path(0);
        if (result.isMissingNode() || result.isNull()) {
            throw new IllegalArgumentException("未找到城市：" + city);
        }
        String name = result.path("name").asText(city);
        String country = result.path("country").asText();
        double latitude = requiredNumber(result, "latitude", city);
        double longitude = requiredNumber(result, "longitude", city);
        return new Location(name, country, latitude, longitude);
    }

    private JsonNode currentWeather(Location location) throws IOException, InterruptedException {
        String url = FORECAST_ENDPOINT
                + "?latitude=" + location.latitude()
                + "&longitude=" + location.longitude()
                + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m"
                + "&timezone=auto";
        JsonNode response = response(requester.get(URI.create(url)));
        JsonNode current = response.path("current");
        if (current.isMissingNode() || current.isNull()) {
            throw new IOException("天气服务响应缺少 current 字段");
        }
        JsonNode timezone = response.path("timezone_abbreviation");
        if (!timezone.isMissingNode()) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) current)
                    .put("timezone_abbreviation", timezone.asText());
        }
        return current;
    }

    private static JsonNode response(String body) throws IOException {
        try {
            return ToolSupport.JSON.readTree(body);
        } catch (Exception exception) {
            throw new IOException("天气服务返回了无效数据", exception);
        }
    }

    private static double requiredNumber(JsonNode node, String field, String city) {
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) {
            throw new IllegalArgumentException("城市坐标不完整：" + city);
        }
        return value.asDouble();
    }

    private static String weatherCodeDescription(int code) {
        return switch (code) {
            case 0 -> "晴";
            case 1, 2, 3 -> "多云";
            case 45, 48 -> "雾";
            case 51, 53, 55 -> "毛毛雨";
            case 56, 57 -> "冻毛毛雨";
            case 61, 63, 65 -> "雨";
            case 66, 67 -> "冻雨";
            case 71, 73, 75, 77 -> "雪";
            case 80, 81, 82 -> "阵雨";
            case 85, 86 -> "阵雪";
            case 95 -> "雷暴";
            case 96, 99 -> "伴冰雹的雷暴";
            default -> "未知天气代码：" + code;
        };
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }

    @FunctionalInterface
    interface HttpRequester {
        String get(URI uri) throws IOException, InterruptedException;
    }

    private static final class JdkHttpRequester implements HttpRequester {
        private final HttpClient client = HttpClient.newBuilder()
                .connectTimeout(REQUEST_TIMEOUT)
                .build();

        @Override
        public String get(URI uri) throws IOException, InterruptedException {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .GET()
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json")
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("天气服务返回 HTTP " + response.statusCode());
            }
            return response.body();
        }
    }

    private record Location(String name, String country, double latitude, double longitude) {
    }
}
