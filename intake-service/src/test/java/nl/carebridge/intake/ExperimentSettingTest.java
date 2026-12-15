package nl.carebridge.intake;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Extra feature nr 4, experiment 3, ON PURPOSE: removed with the setting by the hotfix that follows. */
@Tag("unit")
class ExperimentSettingTest {

	@Test
	void keepsTheSetting() {
		assertThat(new ExperimentSetting("a value").value()).isEqualTo("a value");
	}
}
