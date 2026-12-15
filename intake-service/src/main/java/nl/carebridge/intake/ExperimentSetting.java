package nl.carebridge.intake;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Extra feature nr 4, experiment 3, ON PURPOSE: a new setting that the tests and the local environment provide, but
 * production (Azure) does not, as when someone forgets to add a new setting to production. Without it the service
 * cannot start. It is removed again by the hotfix that follows the experiment.
 */
@Component
public class ExperimentSetting {

	private final String value;

	public ExperimentSetting(@Value("${carebridge.experiment.required-setting}") String value) {
		this.value = value;
	}

	public String value() {
		return value;
	}
}
