package com.ym.ai_story_studio_server.provider;

import com.ym.ai_story_studio_server.entity.AiModel;
import com.ym.ai_story_studio_server.mapper.AiModelMapper;
import com.ym.ai_story_studio_server.service.ChargingService;
import com.ym.ai_story_studio_server.service.impl.AiModelServiceImpl;
import java.util.List;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VerifiedMediaCatalogAndChargingTest {

    @Test
    void exposesOnlyVerifiedImageAndVideoModelsWithoutRefreshingTextCatalog() {
        AiModelMapper mapper = mock(AiModelMapper.class);
        OfficialModelCatalog catalog = mock(OfficialModelCatalog.class);
        TextModelPolicy policy = new TextModelPolicy(mock(TextGenerationProvider.class));
        AiModelServiceImpl service = new AiModelServiceImpl(mapper, catalog, policy);

        when(mapper.selectList(any())).thenReturn(List.of(
                model("agnes-image-2.5-flash", "IMAGE", "Agnes", 1),
                model("cogview-3-flash", "IMAGE", "Zhipu", 1),
                model("legacy-jimeng", "IMAGE", "JiMeng", 1)
        ));
        var imageModels = service.getEnabledModelsByType("IMAGE");
        assertThat(imageModels).extracting(m -> m.getCode())
                .containsExactly("agnes-image-2.5-flash", "cogview-3-flash");

        when(mapper.selectList(any())).thenReturn(List.of(
                model("agnes-video-2.5-flash", "VIDEO", "Agnes", 1),
                model("cogvideox-flash", "VIDEO", "Zhipu", 1),
                model("sora-2", "VIDEO", "OpenAI", 1)
        ));
        var videoModels = service.getEnabledModelsByType("VIDEO");
        assertThat(videoModels).extracting(m -> m.getCode())
                .containsExactly("agnes-video-2.5-flash", "cogvideox-flash");

        verify(catalog, never()).refreshIfStale();
    }

    @Test
    void officialCatalogRefreshPreservesVerifiedMediaModels() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE ai_models(
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    code VARCHAR(100) UNIQUE,
                    name VARCHAR(200),
                    type VARCHAR(50),
                    provider VARCHAR(100),
                    enabled INT,
                    sort_order INT,
                    description VARCHAR(2000),
                    source_url VARCHAR(512),
                    upstream_metadata VARCHAR(4000),
                    upstream_present INT,
                    catalog_revision VARCHAR(36)
                )
                """);
        try {
            jdbc.update("INSERT INTO ai_models(code,name,type,provider,enabled,sort_order,upstream_present) VALUES('agnes-image-2.5-flash','Agnes 图片','IMAGE','Agnes',1,1,1)");
            jdbc.update("INSERT INTO ai_models(code,name,type,provider,enabled,sort_order,upstream_present) VALUES('agnes-video-2.5-flash','Agnes 视频','VIDEO','Agnes',1,1,1)");
            jdbc.update("INSERT INTO ai_models(code,name,type,provider,enabled,sort_order,upstream_present) VALUES('stale-text','Old','LANGUAGE','Legacy',1,1,1)");

            var client = mock(OfficialModelCatalogClient.class);
            when(client.fetch()).thenReturn(List.of(
                    new OfficialModelCatalogClient.Model("deepseek-chat", "DeepSeek", "DeepSeek", "LANGUAGE", "https://api.deepseek.com/models", "{}")
            ));
            var catalog = new OfficialModelCatalog(client, jdbc, new DataSourceTransactionManager(source));
            catalog.refresh();

            assertThat(jdbc.queryForList("SELECT code FROM ai_models", String.class))
                    .containsExactlyInAnyOrder("agnes-image-2.5-flash", "agnes-video-2.5-flash", "deepseek-chat");
        } finally {
            jdbc.execute("SHUTDOWN");
        }
    }

    @Test
    void chargingServiceChargesZeroPointsForCompetitionDemo() {
        ChargingService charging = new ChargingService();
        var imageResult = charging.charge(ChargingService.ChargingRequest.builder()
                .jobId(1L)
                .bizType("IMAGE_GENERATION")
                .modelCode(VerifiedMediaModels.AGNES_IMAGE)
                .quantity(1)
                .build());
        assertThat(imageResult.getSuccess()).isTrue();
        assertThat(imageResult.getTotalCost()).isZero();
        assertThat(imageResult.getUnitPrice()).isZero();

        var videoResult = charging.charge(ChargingService.ChargingRequest.builder()
                .jobId(2L)
                .bizType("VIDEO_GENERATION")
                .modelCode(VerifiedMediaModels.AGNES_VIDEO)
                .quantity(5)
                .build());
        assertThat(videoResult.getSuccess()).isTrue();
        assertThat(videoResult.getTotalCost()).isZero();
    }

    private static AiModel model(String code, String type, String provider, int enabled) {
        AiModel m = new AiModel();
        m.setCode(code);
        m.setName(code);
        m.setType(type);
        m.setProvider(provider);
        m.setEnabled(enabled);
        m.setUpstreamPresent(1);
        return m;
    }
}
