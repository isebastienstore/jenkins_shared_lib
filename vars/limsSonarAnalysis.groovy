import sn.ct2s.jenkins.lims.PipelineArguments

def call(Map options) {
    String installationName = PipelineArguments.required(options, 'installationName')
    String credentialsId = PipelineArguments.required(options, 'credentialsId')
    boolean skipFrontendTests = PipelineArguments.flag(options, 'skipFrontendTests', false)

    withSonarQubeEnv(installationName: installationName, credentialsId: credentialsId) {
        if (skipFrontendTests) {
            // initialize imports sonar-project.properties without rebuilding or cleaning target/.
            sh './mvnw -ntp -Pprod initialize org.sonarsource.scanner.maven:sonar-maven-plugin:5.1.0.4751:sonar -Dsonar.host.url="$SONAR_HOST_URL" -Dsonar.testExecutionReportPaths= -Dsonar.javascript.lcov.reportPaths= --batch-mode'
        } else {
            sh './mvnw -ntp -Pprod initialize org.sonarsource.scanner.maven:sonar-maven-plugin:5.1.0.4751:sonar -Dsonar.host.url="$SONAR_HOST_URL" --batch-mode'
        }
    }
}
