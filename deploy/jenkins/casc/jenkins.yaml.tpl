# Jenkins Configuration as Code (Jenkins tren Mac). install-jenkins-mac.sh thay cac @...@
# roi ghi ra $JENKINS_HOME/casc/jenkins.yaml. Ap lai moi lan Jenkins khoi dong: sua o git,
# khong sua tren UI.
# ${admin_password} doc tu $JENKINS_HOME/casc/secrets/admin_password (bien SECRETS).
jenkins:
  systemMessage: "HVTra: Jenkins tren Mac, build + deploy box 1 qua SSH. Cau hinh trong deploy/jenkins/."
  numExecutors: 1
  mode: NORMAL
  securityRealm:
    local:
      allowsSignup: false
      users:
        - id: "admin"
          password: "${admin_password}"
  authorizationStrategy:
    loggedInUsersCanDoAnything:
      allowAnonymousRead: false
  globalNodeProperties:
    - envVars:
        env:
          - key: "BOX1_HOST"
            value: "@BOX1_HOST@"

credentials:
  system:
    domainCredentials:
      - credentials:
          - basicSSHUserPrivateKey:
              scope: GLOBAL
              id: "box1-ssh"
              description: "SSH vao box 1"
              username: "@BOX1_USER@"
              privateKeySource:
                directEntry:
                  privateKey: "${readFile:@SSH_KEY@}"

unclassified:
  location:
    url: "http://127.0.0.1:@PORT@/"

security:
  globalJobDslSecurityConfiguration:
    useScriptSecurity: false

jobs:
  - script: |
      pipelineJob('hvtra-box1-deploy') {
        description('Build + deploy box 1 tu nhanh @BRANCH@. Pipeline: deploy/jenkins/Jenkinsfile.')
        definition {
          cpsScm {
            scm {
              git {
                remote { url('@REPO_URL@') }
                branch('*/@BRANCH@')
              }
            }
            scriptPath('deploy/jenkins/Jenkinsfile')
            lightweight(true)
          }
        }
      }
