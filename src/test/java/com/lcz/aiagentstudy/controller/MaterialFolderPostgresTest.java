package com.lcz.aiagentstudy.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lcz.aiagentstudy.constant.SessionKeys;
import com.lcz.aiagentstudy.repository.KnowledgeItemRepository;
import com.lcz.aiagentstudy.repository.MaterialFolderRepository;
import com.lcz.aiagentstudy.repository.StudyDocumentRepository;
import com.lcz.aiagentstudy.service.DocumentTextExtractor;
import com.lcz.aiagentstudy.service.KnowledgeService;
import com.lcz.aiagentstudy.service.StudyDocumentService;
import com.lcz.aiagentstudy.web.CurrentUserResolver;
import com.lcz.aiagentstudy.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("postgres")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = MaterialFolderPostgresTest.Database.class)
@Transactional
class MaterialFolderPostgresTest {
    @Autowired JdbcTemplate jdbc;

    private MockMvc mvc;
    private UUID owner;
    private UUID otherUser;

    @BeforeEach
    void setUp() {
        var folders = new MaterialFolderRepository(jdbc);
        var documents = new StudyDocumentRepository(jdbc);
        var user = new CurrentUserResolver();
        // Moving an existing document only needs the repository. The model and index are unused.
        var knowledge = new KnowledgeService(new KnowledgeItemRepository(jdbc), mock(), mock(), mock(), mock());
        mvc = MockMvcBuilders.standaloneSetup(new MaterialFolderController(user, folders),
                        new StudyDocumentController(user, new StudyDocumentService(documents), folders, documents),
                        new KnowledgeItemController(user, knowledge, new DocumentTextExtractor(), folders))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        owner = createUser();
        otherUser = createUser();
    }

    @Test
    void createsAndRenamesFoldersOnlyForTheirOwner() throws Exception {
        mvc.perform(get("/material-folders")).andExpect(status().isUnauthorized());
        UUID folder = createFolder(owner, "  Review  ");
        createFolder(otherUser, "Review");

        mvc.perform(patch("/material-folders/{id}", folder).session(session(otherUser))
                        .contentType(APPLICATION_JSON).content("""
                                {"name":"Changed by another user"}
                                """))
                .andExpect(status().isForbidden());

        mvc.perform(get("/material-folders").session(session(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(folder.toString()))
                .andExpect(jsonPath("$[0].name").value("Review"));
        mvc.perform(patch("/material-folders/{id}", folder).session(session(owner))
                        .contentType(APPLICATION_JSON).content("""
                                {"name":"Practiced"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Practiced"));
        assertThat(jdbc.queryForObject("select name from t_material_folder where id = ?", String.class, folder))
                .isEqualTo("Practiced");
    }

    @ParameterizedTest
    @CsvSource({
            "/knowledge-items/documents/{id}/folder, t_knowledge_document",
            "/study-documents/{id}/folder, t_study_document"
    })
    void movesOwnedMaterialsAndRejectsCrossAccountMoves(String endpoint, String table) throws Exception {
        UUID document = UUID.randomUUID();
        jdbc.update("insert into t_knowledge_document (id, user_id, title) values (?, ?, ?)",
                document, owner, "Test chapter collection");
        jdbc.update("""
                        insert into t_study_document (id, user_id, filename, format, page_count, file_bytes)
                        values (?, ?, 'test.pdf', 'PDF', 1, ?)
                        """, document, owner, new byte[]{1});
        UUID ownFolder = createFolder(owner, "Own folder");
        UUID foreignFolder = createFolder(otherUser, "Other folder");

        move(endpoint, document, owner, ownFolder).andExpect(status().isNoContent());
        assertDocumentPlacement(table, document, ownFolder);

        move(endpoint, document, owner, foreignFolder).andExpect(status().isForbidden());
        assertDocumentPlacement(table, document, ownFolder);
        move(endpoint, document, otherUser, foreignFolder).andExpect(status().isForbidden());
        assertDocumentPlacement(table, document, ownFolder);

        move(endpoint, document, owner, null).andExpect(status().isNoContent());
        assertDocumentPlacement(table, document, null);
    }

    private UUID createUser() {
        UUID userId = UUID.randomUUID();
        jdbc.update("insert into t_user (id, username, password_hash) values (?, ?, ?)",
                userId, "test-" + userId, "unused");
        return userId;
    }

    private UUID createFolder(UUID userId, String name) throws Exception {
        var json = new ObjectMapper();
        var response = mvc.perform(post("/material-folders").session(session(userId))
                        .contentType(APPLICATION_JSON).content(json.createObjectNode().put("name", name).toString()))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsString()).get("id").asText());
    }

    private ResultActions move(String endpoint, UUID document, UUID userId, UUID folder) throws Exception {
        var body = new ObjectMapper().createObjectNode().put("folderId", folder == null ? null : folder.toString());
        return mvc.perform(patch(endpoint, document).session(session(userId))
                .contentType(APPLICATION_JSON).content(body.toString()));
    }

    private void assertDocumentPlacement(String table, UUID document, UUID folder) {
        assertThat(jdbc.queryForMap("select user_id, folder_id from " + table + " where id = ?", document))
                .containsEntry("user_id", owner)
                .containsEntry("folder_id", folder);
    }

    private static MockHttpSession session(UUID userId) {
        var session = new MockHttpSession();
        session.setAttribute(SessionKeys.USER_ID, userId);
        return session;
    }

    @Configuration(proxyBeanMethods = false)
    static class Database {
        @Bean
        DataSource dataSource() {
            String url = System.getenv("STUDY_TEST_DB_URL");
            if (url == null || !url.startsWith("jdbc:postgresql:")) {
                throw new IllegalStateException("Set STUDY_TEST_DB_URL to a disposable PostgreSQL database");
            }
            var source = new DriverManagerDataSource(url, System.getenv("STUDY_TEST_DB_USER"),
                    System.getenv("STUDY_TEST_DB_PASSWORD"));
            new ResourceDatabasePopulator(new FileSystemResource("db/schema.sql")).execute(source);
            return source;
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource source) {
            return new JdbcTemplate(source);
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }
    }
}
