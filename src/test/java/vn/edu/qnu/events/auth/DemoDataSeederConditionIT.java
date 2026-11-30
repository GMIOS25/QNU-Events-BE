package vn.edu.qnu.events.auth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.seed.enabled=false",
        "app.scheduling.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=2"
})
@ActiveProfiles("dev")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DemoDataSeederConditionIT {

    @Autowired
    private ObjectProvider<DemoDataSeeder> demoDataSeederProvider;

    @Test
    @DisplayName("DemoDataSeeder không được nạp khi app.seed.enabled=false dù chạy profile dev")
    void demoDataSeederDisabledWhenFlagFalse() {
        assertThat(demoDataSeederProvider.getIfAvailable()).isNull();
    }
}
