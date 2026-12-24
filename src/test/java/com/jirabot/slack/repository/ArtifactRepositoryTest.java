package com.jirabot.slack.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.jirabot.slack.entity.ArtifactAssetEntity;
import com.jirabot.slack.entity.ArtifactEntity;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ArtifactRepositoryTest {

    @Autowired
    private ArtifactRepository repository;
    @Autowired
    private ArtifactAssetRepository assets;

    @Test
    void summaryCarriesSourceFormat_defaultingToHtml() {
        long html = repository.saveAndFlush(new ArtifactEntity("h", "a", "<p>")).getId();
        long md = repository.saveAndFlush(new ArtifactEntity("m", "a", "# m", ArtifactEntity.MARKDOWN)).getId();

        List<ArtifactRepository.ArtifactSummary> list = repository.findAllSummaries();
        assertThat(list).filteredOn(s -> s.getId() == html).singleElement()
                .extracting(ArtifactRepository.ArtifactSummary::getSourceFormat).isEqualTo("html");
        assertThat(list).filteredOn(s -> s.getId() == md).singleElement()
                .extracting(ArtifactRepository.ArtifactSummary::getSourceFormat).isEqualTo("md");
    }

    @Test
    void assetsAreListedForOneArtifactOnly_inPathOrder() {
        long a = repository.saveAndFlush(new ArtifactEntity("a", "x", "<p>")).getId();
        long b = repository.saveAndFlush(new ArtifactEntity("b", "x", "<p>")).getId();
        assets.saveAllAndFlush(List.of(new ArtifactAssetEntity(a, "z.png", "image/png", new byte[]{1}),
                new ArtifactAssetEntity(a, "b.png", "image/png", new byte[]{2}),
                new ArtifactAssetEntity(b, "other.png", "image/png", new byte[]{3})));

        assertThat(assets.findByArtifactIdOrderByPath(a)).extracting(ArtifactAssetEntity::getPath)
                .containsExactly("b.png", "z.png");
    }
}
