package io.github.sweetime;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Keeps update operations alive across settings screen recreation and persists
 * the PackageInstaller session so its result can be handled after process death.
 */
final class UpdateController {
    enum InstallResult { IGNORED, PENDING, SUCCEEDED, FAILED }

    record ViewState(Updater.Release release, boolean checking, boolean updating,
                     boolean restoredInstall, String progress, String error) {}

    private static final String PREF_SESSION = "update_installing_session";
    private static final String PREF_TOKEN = "update_install_token";
    private final Handler main = new Handler(Looper.getMainLooper());
    private Updater.Release release;
    private int releaseChannel = -1;
    private boolean checking;
    private boolean updating;
    private boolean restoredInstall;
    private String progress;
    private String error;
    private volatile int installingSession = -1;
    private volatile String installToken;
    private Runnable listener;

    /**
     * Restores an install that a previous process started. The token and
     * id are restored whenever they were saved, so a result that arrives
     * after the installer has dropped the session is still accepted. The
     * busy state is restored only for a committed session the installer
     * still holds. The user can cancel a restored session if the system
     * confirmation was lost.
     * A session that was never committed belongs to a process that died
     * while staging; nothing will report its result, so it is abandoned.
     */
    private void loadPendingSession(Context ctx) {
        // This process is staging or already tracks an install.
        if (updating || (installingSession != -1 && installToken != null)) return;
        SharedPreferences p = Prefs.keyboard(ctx);
        int savedSession = p.getInt(PREF_SESSION, -1);
        String savedToken = p.getString(PREF_TOKEN, null);
        if (savedToken == null || savedToken.isEmpty()) return;
        PackageInstaller.SessionInfo info = null;
        if (savedSession != -1) {
            try {
                info = ctx.getPackageManager().getPackageInstaller().getSessionInfo(savedSession);
            } catch (RuntimeException e) {
                info = null;
            }
        }
        // SessionInfo.isCommitted is Android 10 (API 29)+; on Android 8.1 an
        // existing session after a previous staged install is kept as before.
        boolean committed = info != null && (Build.VERSION.SDK_INT < 29 || info.isCommitted());
        if (savedSession == -1 || (info != null && !committed)) {
            if (info != null) {
                try {
                    ctx.getPackageManager().getPackageInstaller().abandonSession(savedSession);
                } catch (RuntimeException e) {
                    // Already gone.
                }
            }
            clearInstallSession(ctx);
            return;
        }
        installingSession = savedSession;
        installToken = savedToken;
        if (info != null) {
            updating = true;
            restoredInstall = true;
            progress = "インストールの確認を待っています…";
        }
    }

    private void setInstallingSession(Context ctx, String token, int id) {
        // This runs on the install worker before PackageInstaller can deliver a result.
        if (!Prefs.keyboard(ctx).edit().putString(PREF_TOKEN, token).putInt(PREF_SESSION, id).commit()) {
            throw new IllegalStateException("更新セッションを保存できませんでした");
        }
        installingSession = id;
    }

    private void clearInstallSession(Context ctx) {
        restoredInstall = false;
        installingSession = -1;
        installToken = null;
        Prefs.keyboard(ctx).edit()
                .remove(PREF_SESSION)
                .remove(PREF_TOKEN)
                .apply();
    }

    void attach(Context ctx, Runnable listener) {
        this.listener = listener;
        loadPendingSession(ctx);
    }

    void detach(Runnable listener) {
        if (this.listener == listener) this.listener = null;
    }

    private Updater.Release selectedRelease(Context ctx) {
        return releaseChannel == Updater.channel(ctx) ? release : null;
    }

    ViewState viewState(Context ctx) {
        return new ViewState(selectedRelease(ctx), checking, updating, restoredInstall, progress, error);
    }

    boolean newer(Context ctx) {
        Updater.Release selected = selectedRelease(ctx);
        return selected != null && selected.apkUrl != null
                && Updater.isNewer(selected.version, Updater.current(ctx));
    }

    private void notifyUi() {
        if (listener != null) listener.run();
    }

    private boolean abandonInstallSession(Context ctx) {
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        int id = installingSession;
        try {
            if (installer.getSessionInfo(id) != null) installer.abandonSession(id);
        } catch (RuntimeException e) {
            return false;
        }
        return true;
    }

    boolean cancelRestoredInstall(Context ctx) {
        if (!abandonInstallSession(ctx)) return false;
        updating = false;
        clearInstallSession(ctx);
        error = null;
        notifyUi();
        return true;
    }

    /** Asks GitHub for the latest release; `quiet` keeps failures to itself. */
    void check(Context ctx, boolean quiet) {
        loadPendingSession(ctx);
        if (!updating) startCheck(ctx, quiet);
    }

    void channelChanged(Context ctx) {
        if (releaseChannel != Updater.channel(ctx)) {
            release = null;
            releaseChannel = -1;
        }
        if (!updating) error = null;
        if (checking) notifyUi();
        else startCheck(ctx, true);
    }

    private void startCheck(Context ctx, boolean quiet) {
        if (checking) return;
        Context app = ctx.getApplicationContext();
        int channel = Updater.channel(app);
        checking = true;
        if (!quiet) error = null;
        notifyUi();
        new Thread(() -> {
            Updater.Release found = null;
            String failure = null;
            try {
                found = Updater.fetchLatest(app, channel);
            } catch (Exception e) {
                failure = Updater.describe(e);
            }
            final Updater.Release r = found;
            final String failed = failure;
            main.post(() -> {
                checking = false;
                if (channel != Updater.channel(app)) {
                    startCheck(app, true);
                    return;
                }
                if (r != null) {
                    release = r;
                    releaseChannel = channel;
                    Updater.checked(app);
                }
                if (!quiet && failed != null) error = "確認できませんでした: " + failed;
                notifyUi();
            });
        }, "sweet-ime-update-check").start();
    }

    void skipRelease(Context ctx) {
        Updater.Release selected = selectedRelease(ctx);
        if (selected == null) return;
        Updater.skip(ctx, selected.version);
        notifyUi();
    }

    /** Downloads the new APK and hands it to the system installer. */
    void start(Context ctx) {
        Updater.Release r = selectedRelease(ctx);
        if (r == null || r.apkUrl == null || updating) return;
        updating = true;
        error = null;
        progress = "ダウンロードを準備しています…";
        notifyUi();
        Context app = ctx.getApplicationContext();
        String token = UUID.randomUUID().toString();
        installToken = token;
        installingSession = -1;
        new Thread(() -> {
            String failure = null;
            try {
                long[] shownMb = {-1};
                File apk = Updater.download(app, r, (done, total) -> {
                    long mb = done >> 20;
                    if (mb == shownMb[0]) return;
                    shownMb[0] = mb;
                    String t = "ダウンロード中… " + mb + (total > 0 ? " / " + (total >> 20) : "") + " MB";
                    main.post(() -> {
                        progress = t;
                        notifyUi();
                    });
                });
                main.post(() -> {
                    progress = "インストールしています…";
                    notifyUi();
                });
                // The id is recorded before commit. Writing it again here could
                // follow a result that already cleared the record.
                Updater.install(app, apk, token, id -> setInstallingSession(app, token, id));
            } catch (Exception e) {
                failure = Updater.describe(e);
            }
            final String failed = failure;
            main.post(() -> {
                if (failed != null) {
                    updating = false;
                    clearInstallSession(app);
                    error = "更新できませんでした: " + failed;
                }
                notifyUi();
            });
        }, "sweet-ime-update").start();
    }

    /** Processes the result of an install started by this app. */
    @SuppressWarnings("deprecation")
    InstallResult handleInstallStatus(Context ctx, Intent intent, Consumer<Intent> launch) {
        if (intent == null || !Updater.ACTION_INSTALL_STATUS.equals(intent.getAction())) return InstallResult.IGNORED;
        loadPendingSession(ctx);
        // The activity is exported for the launcher, so any app can send this
        // action. The random token is only in the PendingIntent this app gave
        // the installer; the session id alone is predictable.
        String expectedToken = installToken;
        if (expectedToken == null || !expectedToken.equals(intent.getStringExtra(Updater.EXTRA_INSTALL_TOKEN))) {
            return InstallResult.IGNORED;
        }
        // Only accept the result of a session this app started.
        int session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        if (installingSession == -1 || session != installingSession) return InstallResult.IGNORED;
        int s = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) {
                confirmationFailed(ctx, "インストールの確認を開けませんでした");
            } else {
                updating = true;
                progress = "インストールの確認を待っています…";
                try {
                    launch.accept(confirm);
                } catch (RuntimeException e) {
                    confirmationFailed(ctx, "インストールの確認を開けませんでした: " + e.getMessage());
                }
            }
            return InstallResult.PENDING;
        }
        updating = false;
        clearInstallSession(ctx);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        switch (s) {
            case PackageInstaller.STATUS_SUCCESS:
                error = null;
                return InstallResult.SUCCEEDED;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                error = "更新をキャンセルしました";
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                error = "インストール済みのアプリと署名が違うため、更新できませんでした。"
                        + "GitHub のリリースから入れ直してください。";
                break;
            default:
                error = "更新できませんでした" + (msg != null ? ": " + msg : "");
                break;
        }
        return InstallResult.FAILED;
    }

    private void confirmationFailed(Context ctx, String message) {
        error = message;
        if (abandonInstallSession(ctx)) {
            updating = false;
            clearInstallSession(ctx);
        } else {
            updating = true;
            restoredInstall = true;
            progress = message;
        }
    }
}
