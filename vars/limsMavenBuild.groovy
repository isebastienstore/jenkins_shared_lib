import sn.ct2s.jenkins.lims.PipelineArguments

def call(Map options = [:]) {
    boolean skipFrontendTests = PipelineArguments.flag(options, 'skipFrontendTests', false)
    boolean skipIntegrationTests = PipelineArguments.flag(options, 'skipIntegrationTests', false)

    if (skipFrontendTests) {
        echo 'LIMS : tests Angular désactivés pour ce build ; le lint reste actif.'
    }
    if (skipIntegrationTests) {
        echo "LIMS : tests d'intégration Java désactivés pour ce build ; les tests unitaires restent actifs."
    }

    withEnv([
        "LIMS_SKIP_FRONTEND_TESTS=${skipFrontendTests}",
        "LIMS_SKIP_INTEGRATION_TESTS=${skipIntegrationTests}"
    ]) {
        sh './mvnw -ntp -Pprod clean verify -DskipITs="$LIMS_SKIP_INTEGRATION_TESTS" -DskipFrontendTests="$LIMS_SKIP_FRONTEND_TESTS" --batch-mode'
    }

    // npm pretest already runs ESLint when Angular tests are enabled.
    if (skipFrontendTests) {
        sh './npmw run lint'
    }
}
