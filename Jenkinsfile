// 선언형 파이프라인: 테스트 → 빌드 → 이미지(커밋 SHA 태그) → 푸시 → GitOps 매니페스트 태그 커밋.
// 배포는 ArgoCD 가 한다. 이 파이프라인은 클러스터에 직접 접근하지 않는다.
pipeline {
  agent any
  options { timestamps(); disableConcurrentBuilds(); timeout(time: 20, unit: 'MINUTES') }
  environment {
    REGISTRY_PUSH = 'localhost:15050'          // 호스트에서 본 레지스트리 주소(docker push 용)
    REGISTRY_CLUSTER = 'kind-registry:5000'    // 클러스터 안에서 본 같은 레지스트리 주소(매니페스트에 적는 값)
    IMAGE = 'mini-erp'
  }
  stages {
    stage('Skip bot commit') {
      steps {
        script {
          def author = sh(script: 'git log -1 --pretty=%an', returnStdout: true).trim()
          if (author == 'ci-bot') {   // 태그 커밋이 다시 파이프라인을 깨우는 루프를 막는다
            currentBuild.result = 'NOT_BUILT'
            error('ci-bot 커밋이라 건너뜀')
          }
          env.TAG = sh(script: 'git rev-parse --short=8 HEAD', returnStdout: true).trim()
          env.SRC_COMMIT_TS = sh(script: 'git log -1 --pretty=%ct', returnStdout: true).trim()
          echo "TAG=${env.TAG} SRC_COMMIT_TS=${env.SRC_COMMIT_TS}"
        }
      }
    }
    stage('Test') {
      // clean: 지운 테스트의 옛 surefire 리포트가 남아 UNSTABLE 이 되는 것을 막는다(롤백 시험에서 겪음)
      steps { sh 'mvn -B -ntp clean test' }
      post { always { junit 'target/surefire-reports/TEST-*.xml' } }
    }
    stage('Build jar') {
      steps { sh 'mvn -B -ntp -DskipTests package' }
    }
    stage('Image') {
      steps {
        sh '''
          # jar 하나만 담은 작은 빌드 컨텍스트를 만든다(.dockerignore 가 target/ 을 막아 둬서, 그리고 컨텍스트 전송을 줄이려고)
          rm -rf build-ctx && mkdir -p build-ctx/target
          cp Dockerfile.k8s build-ctx/Dockerfile
          cp target/mini-erp-0.1.0.jar build-ctx/target/
          docker build -t ${REGISTRY_PUSH}/${IMAGE}:${TAG} build-ctx
          docker image inspect ${REGISTRY_PUSH}/${IMAGE}:${TAG} --format 'image {{.Id}} {{.Size}}'
        '''
      }
    }
    stage('Scan (Trivy gate)') {
      // 이미지의 OS 패키지와 jar 의존성에서 수정본이 있는 HIGH/CRITICAL 취약점이 하나라도 있으면 여기서 멈춘다.
      steps {
        sh '''
          # .trivyignore(사유와 만료일이 적힌 예외)를 이름 있는 볼륨에 넣어 컨테이너에 전달한다. 호스트 경로를 마운트할 수 없는 구성이라서다.
          docker run --rm -i -v trivy-ignore:/ig --entrypoint sh aquasec/trivy:latest -c 'cat > /ig/.trivyignore' < .trivyignore
          T="docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache -v trivy-ignore:/ig aquasec/trivy:latest image -q --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed --ignorefile /ig/.trivyignore"
          $T --format json ${REGISTRY_PUSH}/${IMAGE}:${TAG} > trivy-report.json
          $T --exit-code 1 --format table ${REGISTRY_PUSH}/${IMAGE}:${TAG}
        '''
      }
      post { always { archiveArtifacts artifacts: 'trivy-report.json', allowEmptyArchive: true } }
    }
    stage('Push') {
      steps { sh 'docker push ${REGISTRY_PUSH}/${IMAGE}:${TAG}' }
    }
    stage('Update GitOps manifest') {
      steps {
        withCredentials([usernamePassword(credentialsId: 'gitea', usernameVariable: 'GU', passwordVariable: 'GP')]) {
          sh '''
            set -e
            git config user.name ci-bot
            git config user.email ci-bot@local.test
            sed -i "s|^\\(\\s*newTag:\\).*|\\1 ${TAG}|" gitops/apps/mini-erp/kustomization.yaml
            git add gitops/apps/mini-erp/kustomization.yaml
            git commit -m "ci: mini-erp ${TAG} 배포 태그 갱신"
            git push http://${GU}:${GP}@gitea:3000/ci-bot/mini-erp.git HEAD:feat/cicd
            echo "MANIFEST_PUSHED_AT=$(date +%s)"
          '''
        }
      }
    }
  }
}
