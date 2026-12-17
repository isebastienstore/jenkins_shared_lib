def call(Map options = [:]) {
    int timeoutMinutes = options.timeoutMinutes == null ? 10 : options.timeoutMinutes as int
    if (timeoutMinutes < 1 || timeoutMinutes > 120) {
        throw new IllegalArgumentException('timeoutMinutes doit être compris entre 1 et 120.')
    }
    Map gateOptions = [abortPipeline: true]
    if (options.webhookSecretId) {
        gateOptions.webhookSecretId = options.webhookSecretId
    }
    timeout(time: timeoutMinutes, unit: 'MINUTES') {
        def gate = waitForQualityGate(gateOptions)
        if (gate.status != 'OK') {
            error "Contrôle qualité SonarQube refusé : ${gate.status}"
        }
    }
}
