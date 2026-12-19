# Azure Students All-in-One VM (Backend + Next.js + Local Stores)

Production runs all-in-one on the Azure VM `doan1-backend` (`https://se214-r11-social.centralindia.cloudapp.azure.com`). Cloudflare Workers deployment has been retired from `.github/workflows/ci-cd.yml`; both backend services and the Next.js frontend are packaged into the immutable Azure Blob release by `.github/workflows/backend-release.yml`. See [Vietnamese start/stop guide](VM_CONTROL_VI.md) and [automatic deployment](AUTO_DEPLOY_VI.md).

## Resources

| Item | Value |
|---|---|
| Subscription | Azure for Students, Enabled; spending limit On |
| Resource group | `doan1-demo-rg` |
| VM | `doan1-backend`, Ubuntu 24.04 x64, Trusted Launch |
| Public IP | `20.219.159.34` |
| Production origin (UI + API + WS) | `https://se214-r11-social.centralindia.cloudapp.azure.com` |
| Release storage account | `doan1deploy165c7def` (private container `releases`) |

All 16 backend services (14 Java 17 JARs + 2 Python Uvicorn services), native Kafka, local PostgreSQL 17, local MongoDB, local Redis, local VersityGW S3 (`/opt/doan/data/s3`), Next.js (`doan-nextjs.service` on `127.0.0.1:3000`), and Caddy run under systemd on the VM. Internal services bind strictly to loopback (`127.0.0.1`). NSG opens TCP 80/443 for Caddy HTTPS. Caddy routes `/api/*`, `/ws*`, `/ws-notifications*` to API Gateway (`127.0.0.1:18080`), `/social-media/*` to public media files, blocks `/post-private/*` with `403`, and serves all remaining routes from Next.js (`127.0.0.1:3000`). Actuator/internal/docs endpoints are never exposed.

The workflow `.github/workflows/backend-release.yml` packages CI-built backend JARs, Python service sources, and the CI-built Next.js production bundle (`frontend.tar`) into private Azure Blob storage. On the VM, `infra/azure/deploy_agent.py` preserves private all-in-one store overrides from `/opt/doan/config/local-stores.json` (must be `0600`, root-only) and `/opt/doan/config/local-s3-root`, and atomically promotes/rolls back both backend services and `doan-nextjs.service`.

> **Upgrade order:** Always install the updated `infra/azure/deploy_agent.py` onto `/opt/doan/deploy-agent/deploy_agent.py` on the VM **before** re-enabling `doan-auto-update.timer` or publishing releases that bundle `frontend.tar`, so the VM agent understands `local-stores.json`, `local-s3-root`, and `doan-nextjs.service`.

## Start and stop

From this workstation, Azure CLI credentials and SSH material stay under ignored `.runtime/state`. With the CLI signed in:

```powershell
./infra/azure/manage-vm.ps1 -Action Status
./infra/azure/manage-vm.ps1 -Action Start
./infra/azure/manage-vm.ps1 -Action Stop
```

`Stop` performs **deallocate**. This stops compute billing; disks and public IP can still consume credit. `Start` brings up the VM, then the boot unit starts Kafka and the Java services sequentially. The app needs these services ready before login/chat works. Cloudflare static frontend remains available while the VM is off, but backend features are unavailable.

No automatic shutdown schedule or paid subscription upgrade has been configured. `Restart=on-failure` retries the boot orchestration if a dependency is temporarily unavailable. Service logs are rotated to bound disk usage. Private SSH key material and exported per-service credentials are not frontend assets.

## Credit estimate

The Microsoft Retail Prices API returned Linux Consumption price **$0.08/hour** for E2as v4 in Central India on 06/10/2026. Compute alone is about $1.92/day or $58.40 per 730-hour month when continuously running. Disk, IP, storage operations and traffic are additional. This is not a promise that $100 can support six months of 24/7 operation.

Student spending limit remains On. Check actual usage in Azure Education Hub/Cost Management; keeping the VM deallocated outside test/demo time can extend credit. Do not upgrade to Pay-As-You-Go when the objective is to stay within the student credit.

Sources: [Retail Prices API](https://learn.microsoft.com/en-us/rest/api/cost-management/retail-prices/azure-retail-prices), [VM billing states](https://learn.microsoft.com/en-us/azure/virtual-machines/states-billing), [Azure for Students FAQ](https://learn.microsoft.com/en-us/azure/education-hub/faq).

## Rebuild / redeploy

Push or merge into `main`. Successful CI triggers `.github/workflows/backend-release.yml`, which builds/packages the backend with `infra/azure/package_backend.py` and publishes a private immutable release to Azure Blob. The installed VM updater (`infra/azure/deploy_agent.py`) applies it on next boot or on its two-minute timer while running. GitHub does not start the VM. Backend changes and new executable modules use the discovery/configuration rules in [AUTO_DEPLOY_VI.md](AUTO_DEPLOY_VI.md).

When the Azure VM hostname changes, update the GitHub Actions repository variables `AZURE_BACKEND_HOST` and `AZURE_PAGES_ORIGIN` (and `/opt/doan/config/local-stores.json` on the VM) before publishing a new release.
