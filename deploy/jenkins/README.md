# Jenkins (chạy trên Mac của dev) → deploy box 1

Jenkins chạy **trên Mac**, còn **việc build image làm trên box 1 qua SSH**:

- Mac Apple Silicon build ra image **arm64**, box 1 là **amd64**. Build giả lập amd64 trên
  Mac thì Maven rất chậm, còn phải đẩy hàng GB image lên.
- Box 1 build native, không cần registry. Đây vẫn là cách deploy tay đang dùng, chỉ khác là
  Jenkins tự làm và chỉ build service có thay đổi.

| File | Vai trò |
|---|---|
| `Jenkinsfile` | Pipeline của job `hvtra-box1-deploy` (chạy trên Mac) |
| `deploy-box1.sh` | Chạy **trên box 1**: Jenkins gửi file này qua stdin của `ssh` |
| `changed-services.sh` | Tính service phải build lại từ `git diff` (gọi trên box 1) |
| `install-jenkins-mac.sh` | Cài/cấu hình Jenkins trên Mac, chạy lại được nhiều lần |
| `plugins.txt`, `casc/jenkins.yaml.tpl` | Plugin + cấu hình + job (JCasC), không qua setup wizard |

## Cài trên Mac

```bash
bash deploy/jenkins/install-jenkins-mac.sh
# mở http://localhost:8099, user admin
cat ~/.jenkins-hvtra/casc/secrets/admin_password
```

- Không cần sudo hay Homebrew: tải `jenkins.war` LTS, dùng Java 21 có sẵn
  (`/usr/libexec/java_home -v 21`). `JENKINS_HOME=~/.jenkins-hvtra`.
- Chỉ nghe `127.0.0.1:8099` (để 8080 cho api-gateway khi chạy local).
- Tự chạy khi đăng nhập Mac bằng LaunchAgent `~/Library/LaunchAgents/vn.hvtra.jenkins.plist`.
  Log: `~/.jenkins-hvtra/jenkins.log`.
- Credential `box1-ssh` (user `ubuntu`) đọc từ `~/Downloads/aws_HVtra.pem` mỗi lần Jenkins
  khởi động. Đổi bằng biến khi cài: `SSH_KEY=... BOX1_HOST=... BRANCH=... bash install-jenkins-mac.sh`.
  Mặc định `BOX1_HOST=3.105.183.44` (Elastic IP của box 1).
- Cấu hình nằm trong git: sửa `casc/jenkins.yaml.tpl` rồi chạy lại script. Sửa trên UI sẽ bị
  JCasC ghi đè ở lần khởi động sau. `UPGRADE=1` để tải bản Jenkins LTS mới.

Gỡ:

```bash
launchctl bootout gui/$(id -u)/vn.hvtra.jenkins
rm ~/Library/LaunchAgents/vn.hvtra.jenkins.plist && rm -rf ~/.jenkins-hvtra
```

## Pipeline

Job theo dõi nhánh `feat/init-front` bằng **poll mỗi ~3 phút** (repo public, không cần
credential GitHub); các push cách nhau dưới 90 giây được gom thành một lần build. Trigger chỉ
được đăng ký sau **lần build đầu**: bấm "Build Now" một lần sau khi cài. Jenkins nằm trên Mac
nên **Mac tắt hoặc ngủ thì không deploy**; mở lại thì lần poll kế tiếp sẽ bắt kịp.

1. **Prepare**: SSH đọc mốc `~/.hvtra/last-deployed-commit` trên box 1 (chưa có thì lấy
   `HEAD` của `~/HVTra`).
2. **Check migrations** (trên Mac): chạy hai lệnh kiểm trong `AGENTS.md` với `--base-ref` là
   mốc đó. Box 1 để `FLYWAY_ENABLED=false`, nên nếu có migration mới pipeline in **cảnh báo**:
   kiểm `flyway_schema_history` trước khi dùng tính năng mới.
3. **Deploy box 1**: `deploy-box1.sh` trên box:
   - `git fetch` + **chỉ fast-forward** `~/HVTra` tới commit đang build. Nếu ở `~/HVTra` có
     commit hoặc sửa tay không có trên origin thì dừng, không ghi đè.
   - Tính service cần build:

     | File đổi | Build lại |
     |---|---|
     | `pom.xml`, `common/**`, `deploy/Dockerfile` | mọi service Java |
     | `services/<X>/**`, `infra/<X>/**` | service compose tên `x` (chữ thường), nếu compose có khai |
     | `web-app/**` | `pos-web` |
     | `deploy/docker-compose.prod.yml` | `up -d` cả stack (compose chỉ tạo lại container có cấu hình đổi) |
     | còn lại (`docs/`, `deploy/nginx/`...) | không gì |

   - Tag image của container **đang chạy** thành `:previous`, `docker compose build <service>`,
     `up -d --no-build --wait`. Không healthy trong 10 phút thì build đỏ, kèm 100 dòng log cuối.
   - Thành công: ghi mốc commit, dọn image treo, giữ build cache tối đa 6GB (disk box 1 chỉ 27GB).

Tham số "Build with Parameters":

- `SERVICES`: trống = tự tính; `all` = mọi service; hoặc ví dụ `order-service pos-web`.
- `ROLLBACK` + `SERVICES`: đưa service về `:previous`, không build, không đổi code hay mốc.
  Service đã rollback giữ `:previous` tới khi code của nó đổi.

Sửa `.env` trên box 1 không làm Jenkins chạy: build tay với `SERVICES` tương ứng.

## Lưu ý

- Từ khi có Jenkins, **đừng** `docker compose up --build` tay trên box 1. Hai nơi cùng
  điều khiển project `hvtra-box1` thì mốc `last-deployed-commit` sẽ sai. Cần gấp thì build tay
  trong Jenkins với `SERVICES`.
- Build vẫn chạy trên box 1 (Maven ~1.3GB RAM, giành CPU với app): push vào giờ ít người dùng.
- Muốn deploy ngay khi push (webhook GitHub) thì Jenkins phải có URL công khai. Trên Mac thì
  không nên mở; poll 3 phút là đủ.
