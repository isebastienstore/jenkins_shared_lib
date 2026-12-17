import groovy.json.JsonSlurper
import sn.ct2s.jenkins.lims.PipelineArguments

/** Lightweight pipeline-step tests: no Jenkins server, AWS credentials or Docker daemon needed. */
class LimsPipelineHarness {
    List<Map> calls = []
    String gateStatus = 'OK'
    boolean failShell = false
    boolean executeShell = false
    Map<String, String> shellEnvironment = [:]

    Script load(String step) {
        Binding binding = new Binding()
        binding.setVariable('echo', { Object message -> calls << [step: 'echo', message: message.toString()] })
        binding.setVariable('error', { Object message -> throw new IllegalStateException(message.toString()) })
        binding.setVariable('withEnv', { List values, Closure body ->
            calls << [step: 'withEnv', values: values.collect { it.toString() }]
            Map previousEnvironment = new LinkedHashMap(shellEnvironment)
            values.each { value ->
                String[] pair = value.toString().split('=', 2)
                shellEnvironment[pair[0]] = pair[1]
            }
            try {
                body()
            } finally {
                shellEnvironment = previousEnvironment
            }
        })
        binding.setVariable('withCredentials', { List credentials, Closure body ->
            calls << [step: 'withCredentials', credentials: credentials]
            body()
        })
        binding.setVariable('string', { Map credential -> credential })
        binding.setVariable('withSonarQubeEnv', { Map settings, Closure body ->
            calls << [step: 'withSonarQubeEnv', settings: settings]
            body()
        })
        binding.setVariable('timeout', { Map settings, Closure body ->
            calls << [step: 'timeout', settings: settings]
            body()
        })
        binding.setVariable('waitForQualityGate', { Map settings ->
            calls << [step: 'waitForQualityGate', settings: settings]
            [status: gateStatus]
        })
        binding.setVariable('archiveArtifacts', { Map settings ->
            calls << [step: 'archiveArtifacts', settings: settings]
        })
        binding.setVariable('sh', { Object command ->
            String shell = command.toString()
            calls << [step: 'sh', script: shell]
            // Parse the actual generated shell command, without running its external tools.
            Process process = new ProcessBuilder('sh', '-n').start()
            process.outputStream.withWriter('UTF-8') { it.write(shell) }
            String diagnostics = process.errorStream.getText('UTF-8')
            assert process.waitFor() == 0 : diagnostics
            if (failShell) {
                throw new IllegalStateException('Échec simulé du scan ou de la commande')
            }
            if (executeShell) {
                ProcessBuilder builder = new ProcessBuilder('sh', '-c', shell)
                builder.environment().putAll(shellEnvironment)
                builder.redirectErrorStream(true)
                Process execution = builder.start()
                String output = execution.inputStream.getText('UTF-8')
                int exitCode = execution.waitFor()
                if (exitCode != 0) {
                    throw new IllegalStateException("Commande simulée en échec : ${exitCode}; ${output}")
                }
            }
            0
        })
        new GroovyShell(getClass().classLoader, binding).parse(new File("vars/${step}.groovy"))
    }
}

int checks = 0
def check = { String name, Closure body ->
    body()
    checks++
    println "PASS ${name}"
}
def rejects = { Closure body ->
    boolean failed = false
    try {
        body()
    } catch (IllegalArgumentException expected) {
        failed = true
    }
    assert failed
}

String uri = '123456789012.dkr.ecr.eu-west-3.amazonaws.com/lims-test'
List<String> tags = ['0123456789ab', 'build-42', 'latest']

check('Maven keeps Java unit tests and runs ESLint while Angular tests are skipped') {
    def harness = new LimsPipelineHarness()
    harness.load('limsMavenBuild').call(skipFrontendTests: true, skipIntegrationTests: true)
    def environment = harness.calls.find { it.step == 'withEnv' }.values
    assert environment.contains('LIMS_SKIP_FRONTEND_TESTS=true')
    assert environment.contains('LIMS_SKIP_INTEGRATION_TESTS=true')
    def commands = harness.calls.findAll { it.step == 'sh' }*.script
    assert commands.size() == 2
    assert commands[0].contains('clean verify')
    assert commands[0].contains('-DskipITs=')
    assert !commands[0].contains('-DskipTests')
    assert commands[1] == './npmw run lint'
}

check('Maven enables all tests by default without duplicating npm pretest') {
    def harness = new LimsPipelineHarness()
    harness.load('limsMavenBuild').call()
    assert harness.calls.find { it.step == 'withEnv' }.values == [
        'LIMS_SKIP_FRONTEND_TESTS=false', 'LIMS_SKIP_INTEGRATION_TESTS=false'
    ]
    assert harness.calls.count { it.step == 'sh' } == 1
}

check('String values cannot accidentally disable tests') {
    rejects { new LimsPipelineHarness().load('limsMavenBuild').call(skipFrontendTests: 'false') }
}

check('Docker builds the explicit commit and build tags') {
    def harness = new LimsPipelineHarness()
    harness.load('limsDockerBuild').call(imageUri: uri, tags: tags, revision: '0123456789ab', buildNumber: '42')
    def values = harness.calls.find { it.step == 'withEnv' }.values
    assert values.contains("LIMS_IMAGE_URI=${uri}".toString())
    assert values.contains('LIMS_IMAGE_TAGS=0123456789ab build-42 latest')
    assert harness.calls.find { it.step == 'sh' }.script.contains('org.opencontainers.image.revision=')
}

check('Docker rejects shell metacharacters in tags and repositories') {
    rejects { PipelineArguments.tags([tags: ['ok; touch /tmp/unwanted']]) }
    rejects { PipelineArguments.imageUri([imageUri: 'registry/test$(echo unwanted)']) }
    rejects { PipelineArguments.tags([tags: []]) }
}

check('ECR keeps credentials out of Groovy shell interpolation and cleans up authentication') {
    def harness = new LimsPipelineHarness()
    harness.load('limsPublishEcr').call(imageUri: uri, tags: tags)
    def credentials = harness.calls.find { it.step == 'withCredentials' }.credentials
    assert credentials*.credentialsId == ['AWS_ACCESS_KEY', 'AWS_SECRET_KEY']
    assert credentials*.variable == ['AWS_ACCESS_KEY_ID', 'AWS_SECRET_ACCESS_KEY']
    String shell = harness.calls.find { it.step == 'sh' }.script
    assert shell.contains('docker-credential-ecr-login')
    assert shell.contains('trap cleanup_ecr_login EXIT')
    assert shell.contains('docker push "$LIMS_IMAGE_URI:$tag"')
    assert !shell.contains('AWS_SECRET_ACCESS_KEY=')
}

check('ECR rejects another registry before requesting credentials') {
    def harness = new LimsPipelineHarness()
    rejects { harness.load('limsPublishEcr').call(imageUri: 'example.com/lims', tags: tags) }
    assert !harness.calls.any { it.step == 'withCredentials' }
}

// Run the generated shell against fake Docker/helper executables. No daemon or AWS access.
def withFakeDocker = { boolean failPush, Closure body ->
    File directory = File.createTempDir('lims-pipeline-test-', '')
    try {
        File docker = new File(directory, 'docker')
        docker.text = '''#!/bin/sh
set -eu
printf 'DOCKER' >> "$LIMS_TOOL_LOG"
for argument in "$@"; do printf ' <%s>' "$argument" >> "$LIMS_TOOL_LOG"; done
printf '\n' >> "$LIMS_TOOL_LOG"
if [ "$1" = push ]; then
    printf 'CONFIG %s\n' "$(cat "$DOCKER_CONFIG/config.json")" >> "$LIMS_TOOL_LOG"
    printf 'DIRECTORY %s\n' "$DOCKER_CONFIG" >> "$LIMS_TOOL_LOG"
    if [ "$FAIL_DOCKER_PUSH" = 1 ]; then exit 17; fi
fi
'''
        assert docker.setExecutable(true)
        File helper = new File(directory, 'docker-credential-ecr-login')
        helper.text = '#!/bin/sh\nexit 0\n'
        assert helper.setExecutable(true)
        File log = new File(directory, 'commands.log')
        def harness = new LimsPipelineHarness(executeShell: true, shellEnvironment: [
            PATH: "${directory.absolutePath}:${System.getenv('PATH')}".toString(),
            LIMS_TOOL_LOG: log.absolutePath,
            FAIL_DOCKER_PUSH: failPush ? '1' : '0'
        ])
        body(harness, log)
    } finally {
        assert directory.deleteDir()
    }
}

check('Docker build shell passes every explicit tag as a separate argument') {
    withFakeDocker(false) { harness, log ->
        harness.load('limsDockerBuild').call(imageUri: uri, tags: tags, revision: '0123456789ab', buildNumber: '42')
        String command = log.text
        tags.each { tag -> assert command.contains("<--tag> <${uri}:${tag}>") }
        assert command.count('<--tag>') == 3
    }
}

check('ECR push shell writes valid helper configuration and removes temporary credentials directory') {
    withFakeDocker(false) { harness, log ->
        harness.load('limsPublishEcr').call(imageUri: uri, tags: tags)
        List<String> lines = log.readLines()
        assert lines.count { it.startsWith('DOCKER <push>') } == 3
        def configuration = new JsonSlurper().parseText(lines.find { it.startsWith('CONFIG ') }.substring(7))
        assert configuration.credHelpers[uri.tokenize('/').first()] == 'ecr-login'
        assert lines.last().startsWith('DOCKER <logout>')
        String temporaryDirectory = lines.find { it.startsWith('DIRECTORY ') }.substring(10)
        assert !new File(temporaryDirectory).exists()
    }
}

check('ECR push failure propagates and still logs out and removes temporary credentials directory') {
    withFakeDocker(true) { harness, log ->
        boolean failed = false
        try {
            harness.load('limsPublishEcr').call(imageUri: uri, tags: tags)
        } catch (IllegalStateException expected) {
            failed = true
        }
        assert failed
        List<String> lines = log.readLines()
        assert lines.count { it.startsWith('DOCKER <push>') } == 1
        assert lines.last().startsWith('DOCKER <logout>')
        String temporaryDirectory = lines.find { it.startsWith('DIRECTORY ') }.substring(10)
        assert !new File(temporaryDirectory).exists()
    }
}

check('Trivy scans an exact image without mounting the Docker socket') {
    def harness = new LimsPipelineHarness()
    harness.load('limsTrivyScan').call(image: "${uri}:0123456789ab", scannerImage: 'aquasec/trivy:0.0.0-test')
    String shell = harness.calls.find { it.step == 'sh' }.script
    assert shell.contains('docker image save')
    assert shell.contains('--input /scan/image.tar')
    assert shell.contains('--exit-code 1')
    assert shell.contains('--user "$(id -u):$(id -g)"')
    assert !shell.contains('docker.sock')
    assert harness.calls.last().settings.artifacts == 'target/security/trivy-image.json'
}

check('Trivy failure blocks the pipeline and still archives the report') {
    def harness = new LimsPipelineHarness(failShell: true)
    boolean failed = false
    try {
        harness.load('limsTrivyScan').call(image: "${uri}:0123456789ab", scannerImage: 'aquasec/trivy:0.0.0-test')
    } catch (IllegalStateException expected) {
        failed = true
    }
    assert failed
    assert harness.calls.last().step == 'archiveArtifacts'
}

check('Trivy rejects latest, unversioned scanners and report paths outside the workspace') {
    rejects { PipelineArguments.imageReference([image: "${uri}:latest"], 'image') }
    rejects { PipelineArguments.imageReference([scannerImage: 'aquasec/trivy'], 'scannerImage') }
    rejects { PipelineArguments.relativeDirectory([reportsDirectory: '../outside'], 'reportsDirectory', 'target/security') }
}

check('Sonar uses the selected Jenkins installation and omits absent Jest reports') {
    def harness = new LimsPipelineHarness()
    harness.load('limsSonarAnalysis').call(installationName: 'sonarqube-lims', credentialsId: 'sonar-lims-token', skipFrontendTests: true)
    assert harness.calls.find { it.step == 'withSonarQubeEnv' }.settings == [
        installationName: 'sonarqube-lims', credentialsId: 'sonar-lims-token'
    ]
    String shell = harness.calls.find { it.step == 'sh' }.script
    assert shell.contains('initialize ')
    assert !shell.contains(' clean ')
    assert shell.contains('-Dsonar.testExecutionReportPaths= ')
    assert shell.contains('-Dsonar.javascript.lcov.reportPaths= ')
    assert shell.contains('-Dsonar.host.url="$SONAR_HOST_URL"')
}

check('Sonar keeps frontend report imports when tests are enabled') {
    def harness = new LimsPipelineHarness()
    harness.load('limsSonarAnalysis').call(installationName: 'sonarqube-lims', credentialsId: 'sonar-lims-token')
    assert !harness.calls.find { it.step == 'sh' }.script.contains('-Dsonar.testExecutionReportPaths=')
}

check('Sonar quality gate waits with a bounded timeout') {
    def harness = new LimsPipelineHarness()
    harness.load('limsQualityGate').call(webhookSecretId: 'sonar-lims-webhook')
    assert harness.calls.find { it.step == 'timeout' }.settings == [time: 10, unit: 'MINUTES']
    assert harness.calls.find { it.step == 'waitForQualityGate' }.settings == [
        abortPipeline: true, webhookSecretId: 'sonar-lims-webhook'
    ]
}

check('Sonar quality gate failure stops the pipeline') {
    def harness = new LimsPipelineHarness(gateStatus: 'ERROR')
    boolean failed = false
    try {
        harness.load('limsQualityGate').call()
    } catch (IllegalStateException expected) {
        failed = true
    }
    assert failed
}

check('Cleanup removes only this build image tags and never prunes volumes') {
    def harness = new LimsPipelineHarness()
    harness.load('limsDockerCleanup').call(imageUri: uri, tags: tags)
    String shell = harness.calls.find { it.step == 'sh' }.script
    assert shell.contains('docker image rm "$LIMS_IMAGE_URI:$tag"')
    assert !shell.contains('prune')
    assert !shell.contains('volume')
}

// Compile every newly introduced global step with the same Groovy generation used by Jenkins.
new File('vars').eachFileMatch(~/lims.*\.groovy/) { file ->
    new GroovyClassLoader(getClass().classLoader).parseClass(file)
}
println "${checks} LIMS checks passed; all lims*.groovy steps compile."
