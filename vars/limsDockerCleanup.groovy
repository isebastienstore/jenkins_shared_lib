import sn.ct2s.jenkins.lims.PipelineArguments

def call(Map options) {
    String imageUri = PipelineArguments.imageUri(options)
    List<String> tags = PipelineArguments.tags(options)
    withEnv(["LIMS_IMAGE_URI=${imageUri}", "LIMS_IMAGE_TAGS=${tags.join(' ')}"]) {
        sh '''
            set -eu
            for tag in $LIMS_IMAGE_TAGS; do
                docker image rm "$LIMS_IMAGE_URI:$tag" >/dev/null 2>&1 || true
            done
        '''.stripIndent()
    }
}
