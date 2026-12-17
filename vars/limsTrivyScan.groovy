import sn.ct2s.jenkins.lims.PipelineArguments

def call(Map options) {
    String image = PipelineArguments.imageReference(options, 'image')
    String scannerImage = PipelineArguments.imageReference(options, 'scannerImage')
    String reportsDirectory = PipelineArguments.relativeDirectory(options, 'reportsDirectory', 'target/security')
    String severity = options.severity ?: 'HIGH,CRITICAL'
    if (!(severity ==~ /(UNKNOWN|LOW|MEDIUM|HIGH|CRITICAL)(,(UNKNOWN|LOW|MEDIUM|HIGH|CRITICAL))*/)) {
        throw new IllegalArgumentException('La liste des sévérités Trivy est invalide.')
    }

    try {
        withEnv([
            "LIMS_SCAN_IMAGE=${image}",
            "LIMS_TRIVY_IMAGE=${scannerImage}",
            "LIMS_SCAN_REPORTS=${reportsDirectory}",
            "LIMS_SCAN_SEVERITY=${severity}"
        ]) {
            sh '''
                set -eu
                mkdir -p "$LIMS_SCAN_REPORTS" .trivy-cache
                reports_path="$(cd "$LIMS_SCAN_REPORTS" && pwd -P)"
                cache_path="$(cd .trivy-cache && pwd -P)"
                scan_path="$(mktemp -d "$PWD/.lims-trivy.XXXXXX")"
                cleanup_scan() { rm -rf "$scan_path"; }
                trap cleanup_scan EXIT

                # Scan an exported image; the scanner does not need the Docker socket.
                docker image save --output "$scan_path/image.tar" "$LIMS_SCAN_IMAGE"
                docker run --rm --user "$(id -u):$(id -g)" \
                    --mount "type=bind,src=$scan_path,dst=/scan,readonly" \
                    --mount "type=bind,src=$reports_path,dst=/reports" \
                    --mount "type=bind,src=$cache_path,dst=/cache" \
                    "$LIMS_TRIVY_IMAGE" image \
                    --input /scan/image.tar --cache-dir /cache \
                    --scanners vuln --severity "$LIMS_SCAN_SEVERITY" \
                    --exit-code 1 --format json --output /reports/trivy-image.json
            '''.stripIndent()
        }
    } finally {
        archiveArtifacts(
            artifacts: "${reportsDirectory}/trivy-image.json",
            allowEmptyArchive: true,
            fingerprint: true
        )
    }
}
