import sn.ct2s.jenkins.lims.PipelineArguments

def call(Map options) {
    String imageUri = PipelineArguments.imageUri(options)
    List<String> tags = PipelineArguments.tags(options)
    String registry = imageUri.tokenize('/').first()
    if (!(registry ==~ /[0-9]{12}\.dkr\.ecr\.[a-z0-9-]+\.amazonaws\.com(\.cn)?/)) {
        throw new IllegalArgumentException('imageUri doit désigner un dépôt Amazon ECR privé.')
    }

    String accessKeyId = options.accessKeyCredentialsId ?: 'AWS_ACCESS_KEY'
    String secretKeyId = options.secretKeyCredentialsId ?: 'AWS_SECRET_KEY'
    withCredentials([
        string(credentialsId: accessKeyId, variable: 'AWS_ACCESS_KEY_ID'),
        string(credentialsId: secretKeyId, variable: 'AWS_SECRET_ACCESS_KEY')
    ]) {
        withEnv([
            "LIMS_IMAGE_URI=${imageUri}",
            "LIMS_IMAGE_TAGS=${tags.join(' ')}",
            "LIMS_IMAGE_REGISTRY=${registry}"
        ]) {
            sh '''
                set -eu
                set +x
                if ! command -v docker-credential-ecr-login >/dev/null 2>&1; then
                    echo "Le helper docker-credential-ecr-login est requis sur l'agent Jenkins."
                    exit 1
                fi
                LIMS_DOCKER_CONFIG_DIRECTORY="$(mktemp -d)"
                export DOCKER_CONFIG="$LIMS_DOCKER_CONFIG_DIRECTORY"
                cleanup_ecr_login() {
                    docker logout "$LIMS_IMAGE_REGISTRY" >/dev/null 2>&1 || true
                    rm -rf "$LIMS_DOCKER_CONFIG_DIRECTORY"
                }
                trap cleanup_ecr_login EXIT
                printf '{"credHelpers":{"%s":"ecr-login"}}\n' "$LIMS_IMAGE_REGISTRY" > "$DOCKER_CONFIG/config.json"
                for tag in $LIMS_IMAGE_TAGS; do
                    docker push "$LIMS_IMAGE_URI:$tag"
                done
            '''.stripIndent()
        }
    }
}
