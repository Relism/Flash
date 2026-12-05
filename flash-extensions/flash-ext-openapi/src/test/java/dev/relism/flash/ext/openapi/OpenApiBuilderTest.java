package dev.relism.flash.ext.openapi;

import dev.relism.flash.http.Request;
import dev.relism.flash.http.RequestHandler;
import dev.relism.flash.http.Response;
import dev.relism.flash.http.ContentType;
import dev.relism.flash.routing.GET;
import dev.relism.flash.routing.Route;
import dev.relism.flash.routing.Verb;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenApiBuilderTest {

    @GET("/users/{id}")
    @ApiOperation(summary = "Get user")
    @Parameter(name = "expand", in = ParameterIn.QUERY, required = false, type = SchemaType.STRING, examples = {"roles", "permissions"})
    @APIResponse(responseCode = "200", description = "User found", content = @Content(schema = UserDto.class))
    static class GetUserHandler extends RequestHandler {
        @Override
        public Object handle(Request request, Response response) {
            return null;
        }
    }

    @GET("/users")
    @ApiOperation(summary = "List users")
    @APIResponse(responseCode = "200", content = @Content(schema = UserDto.class, array = true))
    static class ListUsersHandler extends RequestHandler {
        @Override
        public Object handle(Request request, Response response) {
            return null;
        }
    }

    @GET("/ping")
    @ApiOperation(summary = "Ping")
    @APIResponse(responseCode = "204", description = "No content")
    static class PingHandler extends RequestHandler {
        @Override
        public Object handle(Request request, Response response) {
            return null;
        }
    }

    @GET("/secure")
    @ApiOperation(summary = "Secure")
    @APIResponse(responseCode = "403", description = "Custom forbidden")
    static class SecureHandler extends RequestHandler {
        @Override
        public Object handle(Request request, Response response) {
            return null;
        }
    }

    @GET("/typed")
    @ApiOperation(summary = "Typed")
    @APIResponse(responseCode = "200", content = @Content)
    static class TypedHandler extends RequestHandler {
        @Override
        public UserDto handle(Request request, Response response) {
            return new UserDto();
        }
    }

    @GET("/typed-list")
    @ApiOperation(summary = "Typed list")
    @APIResponse(responseCode = "200", content = @Content)
    static class TypedListHandler extends RequestHandler {
        @Override
        public List<UserDto> handle(Request request, Response response) {
            return List.of();
        }
    }

    @GET("/typed-map")
    @ApiOperation(summary = "Typed map")
    @APIResponse(responseCode = "200", content = @Content)
    static class TypedMapHandler extends RequestHandler {
        @Override
        public Map<String, UserDto> handle(Request request, Response response) {
            return Map.of();
        }
    }

    @GET("/merge")
    @ApiOperation(summary = "Merge")
    @APIResponse(responseCode = "200", description = "Manual 200")
    static class MergeHandler extends RequestHandler {
        @Override
        public Object handle(Request request, Response response) {
            return null;
        }
    }

    @GET("/plain")
    @ApiOperation(summary = "Plain")
    static class PlainHandler extends RequestHandler {
        @Override
        public Object handle(Request request, Response response) {
            return null;
        }
    }

    @Schema(name = "UserDTO", title = "User model", description = "DTO", deprecated = true)
    static class UserDto {
        @SchemaProperty(title = "Identifier", description = "Unique id", required = true, example = "usr-1", enumeration = {"usr-1", "usr-2"})
        public String id;

        public transient String transientField;

        @ArraySchema(uniqueItems = true, minItems = 1)
        public List<String> tags;
    }

    @dev.relism.flash.routing.POST("/bodies")
    @ApiOperation(summary = "Typed body")
    static final class TypedBodyHandler extends JsonLikeHandler<UserDto, UserDto> {
        @Override protected UserDto handle(Request request, Response response, UserDto body) { return body; }
    }

    /** An app's own typed request-handler family. */
    @Consumes(ContentType.JSON)
    static abstract class JsonLikeHandler<I, O> extends RequestHandler {
        @Override public final Object handle(Request request, Response response) throws Exception {
            return handle(request, response, null);
        }
        protected abstract O handle(Request request, Response response, I body) throws Exception;
    }

    @dev.relism.flash.routing.PUT("/declared-body")
    @ApiOperation(summary = "Declared body")
    @RequestBody(value = UserDto.class, array = true, required = false, description = "Users to store")
    static class DeclaredBodyHandler extends RequestHandler {
        @Override public Object handle(Request request, Response response) { return null; }
    }

    @GET("/bare")
    static class BareHandler extends RequestHandler {
        @Override public UserDto handle(Request request, Response response) { return null; }
    }

    @GET("/example")
    @ApiOperation(summary = "Example")
    @APIResponse(responseCode = "200", content = @Content(schema = UserDto.class, example = "{\"id\":\"usr-1\"}"))
    static class ExampleHandler extends RequestHandler {
        @Override public Object handle(Request request, Response response) { return null; }
    }

    @GET("/secure-too")
    @ApiOperation(summary = "Secure too")
    static class SecondSecureHandler extends RequestHandler {
        @Override public Object handle(Request request, Response response) { return null; }
    }

    @GET("/xml")
    @Produces(ContentType.XML)
    @ApiOperation(summary = "Answers XML")
    static class XmlAnswerHandler extends RequestHandler {
        @Override public UserDto handle(Request request, Response response) { return null; }
    }

    @Test
    void the_media_type_of_an_answer_is_the_handler_s_own() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(XmlAnswerHandler.class), XmlAnswerHandler.class.getAnnotation(ApiOperation.class), XmlAnswerHandler.class);

        Map<String, Object> get = getOperation(b.build(), "/xml", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> ok = cast(responses.get("200"));
        Map<String, Object> content = cast(ok.get("content"));

        assertTrue(content.containsKey("application/xml"), content.keySet().toString());
    }

    @Test
    void a_typed_handler_documents_its_body_without_saying_the_type_twice() {
        OpenApiBuilder b = new OpenApiBuilder();
        List<OpenApiContributor> registry = new java.util.ArrayList<>();
        registry.add(new OpenApiContributor() {
            @Override public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .requestType(UserDto.class)
                        .responseType(UserDto.class)
                        .build();
            }
        });
        b.contributors(registry);
        b.addOperation(routeOf(TypedBodyHandler.class), TypedBodyHandler.class.getAnnotation(ApiOperation.class), TypedBodyHandler.class);

        Map<String, Object> post = getOperation(b.build(), "/bodies", "post");
        Map<String, Object> body = cast(post.get("requestBody"));
        Map<String, Object> content = cast(body.get("content"));
        Map<String, Object> json = cast(content.get("application/json"));
        Map<String, Object> schema = cast(json.get("schema"));

        assertEquals(true, body.get("required"));
        assertEquals("#/components/schemas/UserDTO", schema.get("$ref"),
                "the family's own contributor said the type; nothing was guessed from its methods");
    }

    @Test
    void a_contributor_may_replace_a_generated_type_schema() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.contributors(List.of(new OpenApiContributor() {
            @Override public Map<String, Object> schema(java.lang.reflect.Type type) {
                return type == UserDto.class ? Map.of("type", "string", "format", "generated") : null;
            }
        }));
        b.addOperation(routeOf(BareHandler.class), null, BareHandler.class);

        Map<String, Object> responses = cast(getOperation(b.build(), "/bare", "get").get("responses"));
        Map<String, Object> response = cast(responses.get("200"));
        Map<String, Object> content = cast(response.get("content"));
        Map<String, Object> json = cast(content.get("application/json"));
        Map<String, Object> schema = cast(json.get("schema"));

        assertEquals(Map.of("type", "string", "format", "generated"), schema);
    }

    @Test
    void every_contributor_is_told_of_a_type_even_when_another_describes_it() {
        java.util.List<java.lang.reflect.Type> told = new java.util.ArrayList<>();
        OpenApiBuilder b = new OpenApiBuilder();
        b.contributors(List.of(
                new OpenApiContributor() {
                    @Override public Map<String, Object> schema(java.lang.reflect.Type type) {
                        return type == UserDto.class ? Map.of("type", "string") : null;
                    }
                },
                new OpenApiContributor() {
                    @Override public void used(java.lang.reflect.Type type) { told.add(type); }
                }));
        b.addOperation(routeOf(BareHandler.class), null, BareHandler.class);

        assertTrue(told.contains(UserDto.class));
    }

    @Test
    void contributors_that_describe_one_schema_add_their_lists_together() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.contributors(List.of(contributing("a"), contributing("b"), contributing("a")));

        Map<String, Object> components = cast(b.build().get("components"));
        Map<String, Object> schemas = cast(components.get("schemas"));
        Map<String, Object> shared = cast(schemas.get("Shared"));

        assertEquals(List.of("a", "b"), shared.get("required"));
    }

    private static OpenApiContributor contributing(String field) {
        return new OpenApiContributor() {
            @Override public Map<String, Object> componentContributions() {
                return Map.of("schemas", Map.of("Shared", Map.of("required", List.of(field))));
            }
        };
    }

    @Test
    void a_declared_body_wins_and_carries_its_own_shape() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(DeclaredBodyHandler.class), DeclaredBodyHandler.class.getAnnotation(ApiOperation.class), DeclaredBodyHandler.class);

        Map<String, Object> put = getOperation(b.build(), "/declared-body", "put");
        Map<String, Object> body = cast(put.get("requestBody"));
        Map<String, Object> content = cast(body.get("content"));
        Map<String, Object> json = cast(content.get("application/json"));
        Map<String, Object> schema = cast(json.get("schema"));

        assertEquals("Users to store", body.get("description"));
        assertEquals(false, body.get("required"));
        assertEquals("array", schema.get("type"));
    }

    @GET("/internal")
    @Undocumented
    static class InternalHandler extends RequestHandler {
        @Override public Object handle(Request request, Response response) { return null; }
    }

    @Schema(name = "Keyed")
    static class KeyedDto {
        @SchemaProperty(description = "Unique in the project.")
        public String key;

        public String code;
    }

    @GET("/keyed")
    @ApiOperation(summary = "Keyed")
    @APIResponse(responseCode = "200", content = @Content(schema = KeyedDto.class))
    static class KeyedHandler extends RequestHandler {
        @Override public Object handle(Request request, Response response) { return null; }
    }

    /** What a rule means is the contributor's to say; this asserts only that what it says arrives. */
    @Test
    void a_contributor_describes_a_property_and_may_mark_it_required() {
        OpenApiBuilder b = new OpenApiBuilder();
        List<OpenApiContributor> registry = new java.util.ArrayList<>();
        registry.add(new OpenApiContributor() {
            @Override public boolean property(java.lang.reflect.Field field, Map<String, Object> schema) {
                if (!field.getName().equals("key")) return false;
                schema.put("pattern", "[a-z.]+");
                schema.putIfAbsent("description", "Never overwrites what the code already said.");
                return true;
            }
        });
        b.contributors(registry);
        b.addOperation(routeOf(KeyedHandler.class), KeyedHandler.class.getAnnotation(ApiOperation.class), KeyedHandler.class);

        Map<String, Object> components = cast(b.build().get("components"));
        Map<String, Object> schemas = cast(components.get("schemas"));
        Map<String, Object> keyed = cast(schemas.get("Keyed"));
        Map<String, Object> properties = cast(keyed.get("properties"));
        Map<String, Object> key = cast(properties.get("key"));

        assertEquals("[a-z.]+", key.get("pattern"));
        assertEquals("Unique in the project.", key.get("description"), "an explicit description wins");
        assertEquals(List.of("key"), keyed.get("required"));
        Map<String, Object> code = cast(properties.get("code"));
        assertFalse(code.containsKey("pattern"), "the others are untouched");
    }

    @Test
    void a_route_that_says_it_is_not_part_of_the_api_is_left_out() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(InternalHandler.class), null, InternalHandler.class);
        b.addOperation(routeOf(BareHandler.class), null, BareHandler.class);

        Map<String, Object> paths = cast(b.build().get("paths"));

        assertFalse(paths.containsKey("/internal"));
        assertTrue(paths.containsKey("/bare"), "the others are still documented");
    }

    @Test
    void a_route_with_no_annotations_is_still_documented() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(BareHandler.class), null, BareHandler.class);

        Map<String, Object> get = getOperation(b.build(), "/bare", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> ok = cast(responses.get("200"));
        Map<String, Object> content = cast(ok.get("content"));
        Map<String, Object> json = cast(content.get("application/json"));
        Map<String, Object> schema = cast(json.get("schema"));

        assertEquals("#/components/schemas/UserDTO", schema.get("$ref"));
    }

    @Test
    void a_failure_is_documented_with_the_shape_flash_answers_with() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(SecureHandler.class), SecureHandler.class.getAnnotation(ApiOperation.class), SecureHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/secure", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> forbidden = cast(responses.get("403"));
        Map<String, Object> content = cast(forbidden.get("content"));
        Map<String, Object> json = cast(content.get("application/problem+json"));
        Map<String, Object> schema = cast(json.get("schema"));
        Map<String, Object> components = cast(spec.get("components"));
        Map<String, Object> schemas = cast(components.get("schemas"));
        Map<String, Object> problem = cast(schemas.get("Problem"));

        assertEquals("#/components/schemas/Problem", schema.get("$ref"));
        assertEquals(java.util.Set.of("type", "title", "status", "detail", "instance", "errors"),
                ((Map<?, ?>) problem.get("properties")).keySet());
    }

    static class Problem {
        public String code;
    }

    @GET("/problems")
    @APIResponse(responseCode = "200", content = @Content)
    static final class ProblemHandler extends RequestHandler {
        @Override public Problem handle(Request request, Response response) { return null; }
    }

    @Test
    void an_app_type_named_like_the_failure_shape_gets_another_name() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(ProblemHandler.class), null, ProblemHandler.class);
        b.addOperation(routeOf(SecureHandler.class), SecureHandler.class.getAnnotation(ApiOperation.class), SecureHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> components = cast(spec.get("components"));
        Map<String, Object> schemas = cast(components.get("schemas"));
        Map<String, Object> flash = cast(schemas.get("Problem"));
        Map<String, Object> app = cast(schemas.get("Problem2"));

        assertTrue(((Map<?, ?>) flash.get("properties")).containsKey("status"));
        assertEquals(java.util.Set.of("code"), ((Map<?, ?>) app.get("properties")).keySet());
    }

    @Test
    void an_answer_two_operations_share_is_written_once() {
        OpenApiBuilder b = new OpenApiBuilder();
        List<OpenApiContributor> registry = new java.util.ArrayList<>();
        registry.add(new OpenApiContributor() {
            @Override public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .response(401, OpenApiResponseContribution.of("Authentication required"))
                        .build();
            }
        });
        b.contributors(registry);
        b.addOperation(routeOf(SecureHandler.class), SecureHandler.class.getAnnotation(ApiOperation.class), SecureHandler.class);
        b.addOperation(routeOf(SecondSecureHandler.class), SecondSecureHandler.class.getAnnotation(ApiOperation.class), SecondSecureHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> components = cast(spec.get("components"));
        Map<String, Object> shared = cast(components.get("responses"));
        Map<String, Object> firstResponses = cast(getOperation(spec, "/secure", "get").get("responses"));
        Map<String, Object> secondResponses = cast(getOperation(spec, "/secure-too", "get").get("responses"));
        Map<String, Object> first = cast(firstResponses.get("401"));
        Map<String, Object> second = cast(secondResponses.get("401"));
        Map<String, Object> unauthorized = cast(shared.get("Unauthorized"));

        assertEquals("#/components/responses/Unauthorized", first.get("$ref"));
        assertEquals("#/components/responses/Unauthorized", second.get("$ref"));
        assertEquals("Authentication required", unauthorized.get("description"));
    }

    @Test
    void an_example_sits_beside_the_schema() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(ExampleHandler.class), ExampleHandler.class.getAnnotation(ApiOperation.class), ExampleHandler.class);

        Map<String, Object> get = getOperation(b.build(), "/example", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> ok = cast(responses.get("200"));
        Map<String, Object> content = cast(ok.get("content"));
        Map<String, Object> json = cast(content.get("application/json"));

        assertEquals("{\"id\":\"usr-1\"}", json.get("example"));
    }

    @Test
    void builds_single_response_and_parameters_and_schema() {
        OpenApiBuilder b = new OpenApiBuilder().title("X").version("1");
        b.addOperation(routeOf(GetUserHandler.class), GetUserHandler.class.getAnnotation(ApiOperation.class), GetUserHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> paths = cast(spec.get("paths"));
        Map<String, Object> userPath = cast(paths.get("/users/{id}"));
        Map<String, Object> get = cast(userPath.get("get"));

        List<Map<String, Object>> params = cast(get.get("parameters"));
        assertEquals(2, params.size());

        Map<String, Object> responses = cast(get.get("responses"));
        assertTrue(responses.containsKey("200"));

        Map<String, Object> resp200 = cast(responses.get("200"));
        Map<String, Object> content = cast(resp200.get("content"));
        assertTrue(content.containsKey("application/json"));

        Map<String, Object> components = cast(spec.get("components"));
        Map<String, Object> schemas = cast(components.get("schemas"));
        assertTrue(schemas.containsKey("UserDTO"));
        Map<String, Object> userSchema = cast(schemas.get("UserDTO"));
        assertEquals("User model", userSchema.get("title"));
        assertEquals(true, userSchema.get("deprecated"));

        Map<String, Object> properties = cast(userSchema.get("properties"));
        assertFalse(properties.containsKey("transientField"));
        assertTrue(properties.containsKey("id"));
        assertTrue(properties.containsKey("tags"));
    }

    @Test
    void builds_array_response() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(ListUsersHandler.class), ListUsersHandler.class.getAnnotation(ApiOperation.class), ListUsersHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/users", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> resp200 = cast(responses.get("200"));
        Map<String, Object> content = cast(resp200.get("content"));
        Map<String, Object> appJson = cast(content.get("application/json"));
        Map<String, Object> schema = cast(appJson.get("schema"));
        assertEquals("array", schema.get("type"));
    }

    @Test
    void builds_no_content_response_without_content_block() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(PingHandler.class), PingHandler.class.getAnnotation(ApiOperation.class), PingHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/ping", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> resp204 = cast(responses.get("204"));
        assertEquals("No content", resp204.get("description"));
        assertFalse(resp204.containsKey("content"));
    }

    @Test
    void auto_security_responses_are_added_and_manual_wins_sorted() {
        OpenApiBuilder b = new OpenApiBuilder();
        List<OpenApiContributor> registry = new java.util.ArrayList<>();
        registry.add(new OpenApiContributor() {
            @Override
            public Map<String, Object> componentContributions() {
                return Map.of("securitySchemes", Map.of("oidc", Map.of("type", "oauth2")));
            }

            @Override
            public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .security("oidc", List.of())
                        .response(401, OpenApiResponseContribution.of("Authentication required"))
                        .response(403, OpenApiResponseContribution.of("Auto forbidden"))
                        .build();
            }
        });
        b.contributors(registry);
        b.addOperation(routeOf(SecureHandler.class), SecureHandler.class.getAnnotation(ApiOperation.class), SecureHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/secure", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> resp403 = cast(responses.get("403"));
        Map<String, Object> resp401 = cast(responses.get("401"));
        assertEquals(List.of("401", "403"), new java.util.ArrayList<>(responses.keySet()));
        assertEquals("Custom forbidden", resp403.get("description"));
        assertEquals("Authentication required", resp401.get("description"));

        List<Map<String, List<String>>> security = cast(get.get("security"));
        assertNotNull(security);
        assertEquals(1, security.size());
    }

    @Test
    void use_return_type_for_response_schema() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(TypedHandler.class), TypedHandler.class.getAnnotation(ApiOperation.class), TypedHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/typed", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> resp200 = cast(responses.get("200"));
        Map<String, Object> content = cast(resp200.get("content"));
        assertTrue(content.containsKey("application/json"));
    }

    @Test
    void infer_array_schema_from_collection_return_type() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(TypedListHandler.class), TypedListHandler.class.getAnnotation(ApiOperation.class), TypedListHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/typed-list", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> resp200 = cast(responses.get("200"));
        Map<String, Object> content = cast(resp200.get("content"));
        Map<String, Object> appJson = cast(content.get("application/json"));
        Map<String, Object> schema = cast(appJson.get("schema"));
        assertEquals("array", schema.get("type"));
        Map<String, Object> items = cast(schema.get("items"));
        assertEquals("#/components/schemas/UserDTO", items.get("$ref"));
    }

    @Test
    void infer_map_value_schema_from_map_return_type() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(TypedMapHandler.class), TypedMapHandler.class.getAnnotation(ApiOperation.class), TypedMapHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/typed-map", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> resp200 = cast(responses.get("200"));
        Map<String, Object> content = cast(resp200.get("content"));
        Map<String, Object> appJson = cast(content.get("application/json"));
        Map<String, Object> schema = cast(appJson.get("schema"));
        assertEquals("object", schema.get("type"));
        Map<String, Object> additionalProperties = cast(schema.get("additionalProperties"));
        assertEquals("#/components/schemas/UserDTO", additionalProperties.get("$ref"));
    }

    @Test
    void contributor_response_merge_appliesAllResponses_andManualDescriptionWins() {
        OpenApiBuilder b = new OpenApiBuilder();
        List<OpenApiContributor> registry = new java.util.ArrayList<>();
        registry.add(new OpenApiContributor() {
            @Override
            public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .allResponses(OpenApiResponseContribution.builder()
                                .header("X-Trace", Map.of("schema", Map.of("type", "string")))
                                .build())
                        .response(200, OpenApiResponseContribution.of("Auto 200"))
                        .response(429, OpenApiResponseContribution.of("Auto 429"))
                        .build();
            }
        });
        b.contributors(registry);
        b.addOperation(routeOf(MergeHandler.class), MergeHandler.class.getAnnotation(ApiOperation.class), MergeHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/merge", "get");
        Map<String, Object> responses = cast(get.get("responses"));

        Map<String, Object> resp200 = cast(responses.get("200"));
        assertEquals("Manual 200", resp200.get("description"));
        Map<String, Object> headers200 = cast(resp200.get("headers"));
        assertTrue(headers200.containsKey("X-Trace"));

        Map<String, Object> resp429 = cast(responses.get("429"));
        assertEquals("Auto 429", resp429.get("description"));
        Map<String, Object> headers429 = cast(resp429.get("headers"));
        assertTrue(headers429.containsKey("X-Trace"));
    }

    @Test
    void contributor_lastWins_forResponseHeaderCollisions() {
        OpenApiBuilder b = new OpenApiBuilder();
        List<OpenApiContributor> registry = new java.util.ArrayList<>();
        registry.add(new OpenApiContributor() {
            @Override
            public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .response(200, OpenApiResponseContribution.builder()
                                .header("X-RateLimit-Limit", Map.of("description", "old", "schema", Map.of("type", "integer")))
                                .build())
                        .build();
            }
        });
        registry.add(new OpenApiContributor() {
            @Override
            public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .response(200, OpenApiResponseContribution.builder()
                                .header("X-RateLimit-Limit", Map.of("description", "new", "schema", Map.of("type", "integer")))
                                .build())
                        .build();
            }
        });

        b.contributors(registry);
        b.addOperation(routeOf(MergeHandler.class), MergeHandler.class.getAnnotation(ApiOperation.class), MergeHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> get = getOperation(spec, "/merge", "get");
        Map<String, Object> responses = cast(get.get("responses"));
        Map<String, Object> resp200 = cast(responses.get("200"));
        Map<String, Object> headers = cast(resp200.get("headers"));
        Map<String, Object> header = cast(headers.get("X-RateLimit-Limit"));
        assertEquals("new", header.get("description"));
    }

    @Test
    void contributor_merges_into_the_default_response_of_an_operation_without_annotations() {
        OpenApiBuilder b = new OpenApiBuilder();
        List<OpenApiContributor> registry = new java.util.ArrayList<>();
        registry.add(new OpenApiContributor() {
            @Override
            public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .allResponses(OpenApiResponseContribution.builder()
                                .header("X-Trace", Map.of("schema", Map.of("type", "string")))
                                .build())
                        .response(401, OpenApiResponseContribution.of("Authentication required"))
                        .build();
            }
        });
        b.contributors(registry);
        b.addOperation(routeOf(PlainHandler.class), PlainHandler.class.getAnnotation(ApiOperation.class), PlainHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> responses = cast(getOperation(spec, "/plain", "get").get("responses"));
        Map<String, Object> resp200 = cast(responses.get("200"));
        Map<String, Object> resp401 = cast(responses.get("401"));
        Map<String, Object> headers = cast(resp200.get("headers"));
        assertEquals("OK", resp200.get("description"));
        assertTrue(headers.containsKey("X-Trace"));
        assertEquals("Authentication required", resp401.get("description"));
    }

    @Test
    void applicationErrorsReplaceContributedBodiesAndKeepSuccesses() {
        var builder = new OpenApiBuilder().contributors(List.of(new OpenApiContributor() {
            @Override public ErrorResponse errors(Class<?> handler) {
                return new ErrorResponse(Thing.class, "application/problem+json");
            }
            @Override public OpenApiOperationContribution operationFor(Class<?> handler) {
                return OpenApiOperationContribution.builder()
                    .response(401, OpenApiResponseContribution.of("Sign in"))
                    .build();
            }
        }));
        builder.addOperation(routeOf(PlainHandler.class), null, PlainHandler.class);
        Map<String, Object> responses = cast(getOperation(builder.build(), "/plain", "get").get("responses"));
        Map<String, Object> failure = cast(responses.get("401"));
        assertEquals("Sign in", failure.get("description"));
        Map<String, Object> content = cast(failure.get("content"));
        assertTrue(content.containsKey("application/problem+json"));
        assertTrue(responses.containsKey("200"));
    }

    record Thing(String name) {}
    record Box<T>(List<T> items, T first, String note) {}

    @GET("/boxes")
    static class BoxHandler extends RequestHandler {
        @Override public Box<Thing> handle(Request request, Response response) { return null; }
    }

    @Test
    void a_generic_type_with_known_arguments_is_its_own_schema() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.addOperation(routeOf(BoxHandler.class), null, BoxHandler.class);

        Map<String, Object> spec = b.build();
        Map<String, Object> resp200 = cast(cast(getOperation(spec, "/boxes", "get").get("responses"), "200"));
        Map<String, Object> schema = cast(cast(resp200.get("content"), "application/json"));
        assertEquals(Map.of("$ref", "#/components/schemas/BoxThing"), schema.get("schema"));

        Map<String, Object> schemas = cast(cast(spec.get("components"), "schemas"));
        Map<String, Object> properties = cast(cast(schemas.get("BoxThing"), "properties"));
        assertEquals(Map.of("type", "array", "items", Map.of("$ref", "#/components/schemas/Thing")), properties.get("items"));
        assertEquals(Map.of("$ref", "#/components/schemas/Thing"), properties.get("first"));
        assertEquals(Map.of("type", "string"), properties.get("note"));
        assertTrue(schemas.containsKey("Thing"));
    }

    record Shelf<T>(T[] items) {}
    record Node<T>(T value, Node<List<T>> next) {}
    record Mine(BoxMine inner) {}
    record BoxMine(String label) {}

    @GET("/strings") static class StringBoxHandler extends RequestHandler {
        @Override public Box<String> handle(Request request, Response response) { return null; }
    }
    @GET("/shelves") static class ShelfHandler extends RequestHandler {
        @Override public Shelf<Thing> handle(Request request, Response response) { return null; }
    }
    @GET("/nodes") static class NodeHandler extends RequestHandler {
        @Override public Node<Thing> handle(Request request, Response response) { return null; }
    }
    @GET("/arrays") static class ArrayBoxHandler extends RequestHandler {
        @Override public Box<Thing[]> handle(Request request, Response response) { return null; }
    }
    @GET("/mines") static class MineBoxHandler extends RequestHandler {
        @Override public Box<Mine> handle(Request request, Response response) { return null; }
    }

    @Test
    void generic_schemas_keep_their_arguments_apart_and_terminate() {
        OpenApiBuilder b = new OpenApiBuilder();
        for (Class<? extends RequestHandler> h : List.of(BoxHandler.class, StringBoxHandler.class, ShelfHandler.class,
                NodeHandler.class, ArrayBoxHandler.class, MineBoxHandler.class))
            b.addOperation(routeOf(h), null, h);
        Map<String, Object> schemas = cast(cast(b.build().get("components"), "schemas"));

        assertEquals(Map.of("type", "string"), cast(cast(schemas.get("BoxString"), "properties"), "first"));
        assertEquals(Map.of("type", "array", "items", Map.of("$ref", "#/components/schemas/Thing")),
                cast(cast(schemas.get("ShelfThing"), "properties"), "items"));
        assertTrue(schemas.containsKey("NodeThing"), "a type that grows at every level stops instead of recursing");
        assertTrue(schemas.containsKey("BoxThingArray"), schemas.keySet().toString());
        assertEquals(Map.of("type", "string"), cast(cast(schemas.get("BoxMine"), "properties"), "note"));
        assertEquals(Map.of("type", "string"), cast(cast(schemas.get("BoxMine2"), "properties"), "label"),
                "a class met while Box<Mine> is built, named like it, gets a name of its own");
    }

    @Test
    void each_contributor_is_asked_once_per_handler_and_a_declared_parameter_wins() {
        int[] asked = new int[1];
        OpenApiBuilder b = new OpenApiBuilder();
        b.contributors(List.of(new OpenApiContributor() {
            @Override public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                asked[0]++;
                return OpenApiOperationContribution.builder()
                        .parameter(Map.of("name", "expand", "in", "query", "schema", Map.of("type", "integer")))
                        .build();
            }
        }));
        b.addOperation(routeOf(GetUserHandler.class), null, GetUserHandler.class);
        b.build();
        b.build();
        assertEquals(1, asked[0]);
        List<Map<String, Object>> parameters = cast(getOperation(b.build(), "/users/{id}", "get").get("parameters"));
        assertEquals(List.of("id", "expand"), parameters.stream().map(p -> p.get("name")).toList());
        assertEquals("string", ((Map<?, ?>) parameters.get(1).get("schema")).get("type"), "the declared one");
    }

    @Test
    void a_contributor_adds_parameters_after_the_path_s_own() {
        OpenApiBuilder b = new OpenApiBuilder();
        b.contributors(List.of(new OpenApiContributor() {
            @Override public OpenApiOperationContribution operationFor(Class<?> handlerClass) {
                return OpenApiOperationContribution.builder()
                        .parameter(Map.of("name", "size", "in", "query", "schema", Map.of("type", "integer")))
                        .build();
            }
        }));
        b.addOperation(routeOf(GetUserHandler.class), null, GetUserHandler.class);

        List<Map<String, Object>> parameters = cast(getOperation(b.build(), "/users/{id}", "get").get("parameters"));
        assertEquals(List.of("id", "expand", "size"), parameters.stream().map(p -> p.get("name")).toList());
        assertEquals(Map.of("type", "integer"), parameters.get(2).get("schema"));
    }

    private static Object cast(Object map, String key) {
        return ((Map<?, ?>) map).get(key);
    }

    private static Map<String, Object> getOperation(Map<String, Object> spec, String path, String method) {
        Map<String, Object> paths = cast(spec.get("paths"));
        Map<String, Object> pathItem = cast(paths.get(path));
        return cast(pathItem.get(method));
    }

    public record Inner(int size) {}
    public record Outer(String name, Inner inner, List<Inner> more) {}

    @Test
    void aTypeAsAStandaloneJsonSchema() {
        Map<String, Object> schema = new OpenApiBuilder().jsonSchema(Outer.class);
        assertEquals("object", schema.get("type"));
        Map<String, Object> properties = cast(schema.get("properties"));
        assertEquals(Map.of("$ref", "#/$defs/Inner"), properties.get("inner"));
        Map<String, Object> defs = cast(schema.get("$defs"));
        assertTrue(defs.containsKey("Inner"), defs.toString());
        assertFalse(schema.toString().contains("#/components/"), schema.toString());
    }

    @Test
    void standaloneSchemasIncludeContributedDefinitionsAndMergeThem() {
        var builder = new OpenApiBuilder().contributors(List.of(new OpenApiContributor() {
            @Override public Map<String, Object> schema(Type type) {
                return type == Inner.class ? Map.of("$ref", "#/components/schemas/Shared") : null;
            }

            @Override public Map<String, Object> componentContributions() {
                return Map.of("schemas", Map.of("Shared", Map.of("type", "string", "minLength", 2)));
            }
        }, new OpenApiContributor() {
            @Override public Map<String, Object> componentContributions() {
                return Map.of("schemas", Map.of("Shared", Map.of("minLength", 3)));
            }
        }));
        Map<String, Object> result = builder.jsonSchema(Outer.class);
        Map<String, Object> properties = cast(result.get("properties"));
        Map<String, Object> defs = cast(result.get("$defs"));
        assertEquals(Map.of("$ref", "#/$defs/Shared"), properties.get("inner"));
        assertEquals(Map.of("type", "string", "minLength", 3), defs.get("Shared"));
    }

    @Test
    void standaloneContributorRootsKeepTheirOwnRefsAndDefinitions() {
        var root = Map.<String, Object>of(
                "$ref", "#/$defs/Local",
                "$defs", Map.of("Local", Map.of("type", "string")));
        var builder = new OpenApiBuilder().contributors(List.of(new OpenApiContributor() {
            @Override public Map<String, Object> schema(Type type) {
                return root;
            }

            @Override public Map<String, Object> componentContributions() {
                return Map.of("schemas", Map.of("Shared", Map.of("type", "integer")));
            }
        }));
        assertEquals(Map.of(
                "$ref", "#/$defs/Local",
                "$defs", Map.of("Local", Map.of("type", "string"), "Shared", Map.of("type", "integer"))),
                builder.jsonSchema(Outer.class));
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object value) {
        return (T) value;
    }

    /** The route a handler class declares through its routing annotation. */
    private static Route routeOf(Class<? extends dev.relism.flash.http.Handler> handler) {
        for (java.lang.annotation.Annotation annotation : handler.getAnnotations()) {
            Verb verb = annotation.annotationType().getAnnotation(Verb.class);
            if (verb == null) continue;
            try {
                String path = (String) annotation.annotationType().getMethod("value").invoke(annotation);
                return new Route(verb.value(), path, handler, List.of());
            } catch (ReflectiveOperationException broken) {
                throw new IllegalStateException(broken);
            }
        }
        throw new IllegalArgumentException(handler + " declares no route");
    }
}
