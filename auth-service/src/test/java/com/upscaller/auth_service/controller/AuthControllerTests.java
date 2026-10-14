package com.upscaller.auth_service.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.auth_service.entity.UserEntity;
import com.upscaller.auth_service.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AuthControllerTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private UserRepository userRepository;

    private String encodedPassword;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
        encodedPassword = passwordEncoder.encode("testpassword123");
        UserEntity user = new UserEntity("testuser", encodedPassword, "test@example.com", "ROLE_USER");
        userRepository.save(user);
    }

    @Test
    void register_ShouldReturnCreated_WhenValidRequest() throws Exception {
        String requestBody = """
            {
                "username": "newuser",
                "password": "securepass123",
                "email": "newuser@example.com"
            }
            """;

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("User registered successfully"));
    }

    @Test
    void register_ShouldReturnConflict_WhenUsernameTaken() throws Exception {
        String requestBody = """
            {
                "username": "testuser",
                "password": "securepass123",
                "email": "newemail@example.com"
            }
            """;

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("Username already taken"));
    }

    @Test
    void register_ShouldReturnConflict_WhenEmailTaken() throws Exception {
        UserEntity existingUser = new UserEntity("anotheruser", encodedPassword, "taken@example.com", "ROLE_USER");
        userRepository.save(existingUser);

        String requestBody = """
            {
                "username": "newuser2",
                "password": "securepass123",
                "email": "taken@example.com"
            }
            """;

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("Email already registered"));
    }

    @Test
    void login_ShouldReturnToken_WhenValidCredentials() throws Exception {
        String requestBody = """
            {
                "username": "testuser",
                "password": "testpassword123"
            }
            """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.access_token").exists())
                .andExpect(jsonPath("$.expires_in").exists());
    }

    @Test
    void login_ShouldReturnJwtWithExpectedClaims() throws Exception {
        String responseContent = login("testuser", "testpassword123")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode responseNode = objectMapper.readTree(responseContent);
        String token = responseNode.get("access_token").asText();
        org.junit.jupiter.api.Assertions.assertNotNull(token);

        String[] parts = token.split("\\.");
        org.junit.jupiter.api.Assertions.assertEquals(3, parts.length);

        String payloadJson = new String(java.util.Base64.getUrlDecoder().decode(parts[1]), java.nio.charset.StandardCharsets.UTF_8);
        JsonNode claims = objectMapper.readTree(payloadJson);

        org.junit.jupiter.api.Assertions.assertEquals("testuser", claims.get("username").asText());
        org.junit.jupiter.api.Assertions.assertNotNull(claims.get("roles"));
        org.junit.jupiter.api.Assertions.assertTrue(claims.get("roles").isArray());
        org.junit.jupiter.api.Assertions.assertEquals("ROLE_USER", claims.get("roles").get(0).asText());

        String scope = claims.get("scope").asText();
        org.junit.jupiter.api.Assertions.assertTrue(scope.contains("ROLE_USER"));
        org.junit.jupiter.api.Assertions.assertTrue(scope.contains("openid"));
    }

    @Test
    void login_ShouldReturnUnauthorized_WhenInvalidPassword() throws Exception {
        String requestBody = """
            {
                "username": "testuser",
                "password": "wrongpassword"
            }
            """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void login_ShouldReturnUnauthorized_WhenUserDoesNotExist() throws Exception {
        String requestBody = """
            {
                "username": "nonexistent",
                "password": "anypassword"
            }
            """;

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void register_ShouldRejectNullFields() throws Exception {
        String requestBody = """
            {
                "username": null,
                "password": "securepass123",
                "email": "newuser@example.com"
            }
            """;

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void register_ShouldRejectEmptyFields() throws Exception {
        String requestBody = """
            {
                "username": "",
                "password": "securepass123",
                "email": ""
            }
            """;

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody)
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    private ResultActions register(String user, String pass, String email) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("username", user, "password", pass, "email", email));
        return mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(body).with(csrf()));
    }

    private ResultActions login(String user, String pass) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("username", user, "password", pass));
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(body).with(csrf()));
    }

    @Test
    void register_ShouldRejectShortPassword() throws Exception {
        register("shortpw", "short", "shortpw@example.com")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.password").exists());
    }

    @Test
    void register_ShouldRejectOverlongPassword() throws Exception {
        register("longpw", "x".repeat(73), "longpw@example.com")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.password").exists());
    }

    @Test
    void register_ShouldRejectInvalidEmailAndUsername() throws Exception {
        register("ab", "securepass123", "not-an-email")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.username").exists())
                .andExpect(jsonPath("$.fields.email").exists());
        register("bad name!", "securepass123", "ok@example.com")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.username").exists());
    }

    @Test
    void register_ShouldRejectMalformedJson() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("{nope").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Bad Request"));
    }

    @Test
    void register_UsernameAndEmailAreCaseInsensitive() throws Exception {
        register("TestUser", "securepass123", "other@example.com")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Username already taken"));
        register("fresh", "securepass123", "TEST@Example.com")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Email already registered"));
    }

    @Test
    void register_StoresNormalizedValuesAndLoginIsCaseInsensitive() throws Exception {
        register("MixedCase", "securepass123", "Mixed@Example.COM").andExpect(status().isCreated());
        UserEntity saved = userRepository.findByUsername("mixedcase").orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals("mixed@example.com", saved.getEmail());
        login("MIXEDCASE", "securepass123").andExpect(status().isOk());
    }

    @Test
    void login_ShouldRejectBlankFields() throws Exception {
        login("", "").andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}").with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void login_UnknownUserAndWrongPasswordGiveIdenticalResponses() throws Exception {
        String unknown = login("ghost", "whatever123").andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String wrong = login("testuser", "whatever123").andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertEquals(unknown, wrong);
    }

    @Test
    void unknownEndpointsRequireAuthenticationWithJson401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    @Test
    void jwks_ShouldNotExposePrivateKeyParameters() throws Exception {
        mockMvc.perform(get("/oauth2/jwks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].d").doesNotExist())
                .andExpect(jsonPath("$.keys[0].p").doesNotExist())
                .andExpect(jsonPath("$.keys[0].q").doesNotExist())
                .andExpect(jsonPath("$.keys[0].n").exists())
                .andExpect(jsonPath("$.keys[0].e").exists());
    }
}