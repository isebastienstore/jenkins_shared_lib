import sn.ct2s.jenkins.lims.PipelineArguments

def call(Map options) {
    String imageUri = PipelineArguments.imageUri(options)
    List<String> tags = PipelineArguments.tags(options)
    String revision = PipelineArguments.required(options, 'revision')
    String buildNumber = PipelineArguments.required(options, 'buildNumber')

    withEnv([
        "LIMS_IMAGE_URI=${imageUri}",
        "LIMS_IMAGE_TAGS=${tags.join(' ')}",
        "LIMS_IMAGE_REVISION=${revision}",
        "LIMS_IMAGE_BUILD_NUMBER=${buildNumber}"
    ]) {
        sh '''
            set -eu
            set --
            for tag in $LIMS_IMAGE_TAGS; do
                set -- "$@" --tag "$LIMS_IMAGE_URI:$tag"
            done
            docker build \
                --label "org.opencontainers.image.revision=$LIMS_IMAGE_REVISION" \
                --label "org.opencontainers.image.version=$LIMS_IMAGE_BUILD_NUMBER" \
                "$@" .
        '''.stripIndent()
    }
}
