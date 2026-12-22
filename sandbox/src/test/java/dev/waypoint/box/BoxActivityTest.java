package dev.waypoint.box;

import android.Manifest;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;
import dev.waypoint.box.BoxActivity.Candidate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35)
public class BoxActivityTest {
    private static final String PKG = "com.example.notes";
    private static final String MOTION = Manifest.permission.ACTIVITY_RECOGNITION;
    private static final String CAMERA = Manifest.permission.CAMERA;
    private static final String NOTIFICATIONS = Manifest.permission.POST_NOTIFICATIONS;
    private Context context;
    private PackageManager pm;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        pm = context.getPackageManager();
        Container.imports(context).edit().clear().apply();
    }

    @Test public void launchChecksMotionFromApi29AndNotificationsFromApi33() {
        var app = shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(MOTION, NOTIFICATIONS);
        assertTrue(BoxActivity.hasMotionPermission(context, 28));
        assertArrayEquals(new String[0], BoxActivity.missingLaunchPermissions(context, 28));
        assertFalse(BoxActivity.hasMotionPermission(context, 29));
        assertArrayEquals(new String[]{MOTION}, BoxActivity.missingLaunchPermissions(context, 29));
        assertArrayEquals(new String[]{MOTION}, BoxActivity.missingLaunchPermissions(context, 32));
        assertFalse(BoxActivity.hasMotionPermission(context, 33));
        assertArrayEquals(new String[]{NOTIFICATIONS, MOTION}, BoxActivity.missingLaunchPermissions(context, 33));

        app.grantPermissions(MOTION);
        assertTrue(BoxActivity.hasMotionPermission(context, 29));
        assertArrayEquals(new String[0], BoxActivity.missingLaunchPermissions(context, 29));
        assertTrue(BoxActivity.hasMotionPermission(context, 33));
        assertArrayEquals(new String[]{NOTIFICATIONS}, BoxActivity.missingLaunchPermissions(context, 33));
        app.grantPermissions(NOTIFICATIONS);
        assertArrayEquals(new String[0], BoxActivity.missingLaunchPermissions(context, 35));
        app.denyPermissions(MOTION);
        assertArrayEquals(new String[]{MOTION}, BoxActivity.missingLaunchPermissions(context, 35));
    }

    @Test public void simulatedLaunchRequestsBothPermissionsAndStartsPlaybackBeforeResult() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(MOTION, NOTIFICATIONS);
        Intent session = new Intent(context, BoxActivity.class).setData(
            Uri.parse("content://dev.waypoint.mock.session/12341234-0000-0000-0000-000012345678"));
        Container.imports(context).edit().putString(PKG, "Notes").apply();
        BoxApp.ready = true;
        try (var controller = Robolectric.buildActivity(BoxActivity.class, session)) {
            BoxActivity activity = controller.setup().get();
            findText(activity, "同步模拟并启动").performClick();
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            var request = shadowOf(activity).getLastRequestedPermission();
            assertNotNull(request);
            assertEquals(11, request.requestCode);
            assertArrayEquals(new String[]{NOTIFICATIONS, MOTION}, request.requestedPermissions);
            Intent service = shadowOf(activity).getNextStartedService();
            assertEquals(PlaybackService.class.getName(), service.getComponent().getClassName());
            assertEquals(PKG, service.getStringExtra("pkg"));
        } finally {
            BoxApp.ready = false;
        }
    }

    @Test public void motionButtonRequestsOnlyMotionAndReflectsGrantAndRevocation() {
        var app = shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(MOTION);
        BoxApp.ready = true;
        try (var controller = Robolectric.buildActivity(BoxActivity.class)) {
            BoxActivity activity = controller.setup().get();
            TextView button = findText(activity, "申请运动权限（未授权）");
            button.performClick();
            var request = shadowOf(activity).getLastRequestedPermission();
            assertNotNull(request);
            assertEquals(12, request.requestCode);
            assertArrayEquals(new String[]{MOTION}, request.requestedPermissions);
            app.grantPermissions(MOTION);
            activity.onRequestPermissionsResult(12, request.requestedPermissions,
                new int[]{PackageManager.PERMISSION_GRANTED});
            assertEquals("运动权限：已授权", button.getText().toString());
            controller.pause();
            app.denyPermissions(MOTION);
            controller.resume();
            assertEquals("申请运动权限（未授权）", button.getText().toString());
        } finally {
            BoxApp.ready = false;
        }
    }

    @Test public void motionDenialWithoutRationaleOffersHostSettingsOnlyForExplicitRequest() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(MOTION);
        shadowOf(pm).setShouldShowRequestPermissionRationale(MOTION, false);
        BoxApp.ready = true;
        try (var controller = Robolectric.buildActivity(BoxActivity.class)) {
            BoxActivity activity = controller.setup().get();
            String[] permissions = {MOTION};
            int[] denied = {PackageManager.PERMISSION_DENIED};
            activity.onRequestPermissionsResult(11, permissions, denied);
            assertNull(ShadowAlertDialog.getLatestAlertDialog());
            activity.onRequestPermissionsResult(12, permissions, denied);
            AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            Intent settings = shadowOf(activity).getNextStartedActivity();
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.getAction());
            assertEquals("package:" + activity.getPackageName(), settings.getDataString());
        } finally {
            BoxApp.ready = false;
        }
    }

    @Test public void cameraPermissionIsIndependentOfLaunchPermissions() {
        var app = shadowOf(RuntimeEnvironment.getApplication());
        app.grantPermissions(MOTION, NOTIFICATIONS);
        app.denyPermissions(CAMERA);
        assertFalse(BoxActivity.hasCameraPermission(context));
        for (int sdk : new int[]{28, 29, 33, 35, 37}) {
            assertArrayEquals(new String[0], BoxActivity.missingLaunchPermissions(context, sdk));
        }
        app.grantPermissions(CAMERA);
        assertTrue(BoxActivity.hasCameraPermission(context));
    }

    @Test public void cameraButtonRequestsOnlyCameraAndTracksGrantAndRevocation() {
        var app = shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(CAMERA);
        BoxApp.ready = true;
        try (var controller = Robolectric.buildActivity(BoxActivity.class)) {
            BoxActivity activity = controller.setup().get();
            assertNull(shadowOf(activity).getLastRequestedPermission());
            TextView button = findText(activity, "申请相机权限（未授权）");
            button.performClick();
            var request = shadowOf(activity).getLastRequestedPermission();
            assertNotNull(request);
            assertEquals(13, request.requestCode);
            assertArrayEquals(new String[]{CAMERA}, request.requestedPermissions);
            app.grantPermissions(CAMERA);
            activity.onRequestPermissionsResult(13, request.requestedPermissions,
                new int[]{PackageManager.PERMISSION_GRANTED});
            assertEquals("相机权限：已授权", button.getText().toString());
            assertEquals("已获得相机权限", ShadowToast.getTextOfLatestToast());
            controller.pause();
            app.denyPermissions(CAMERA);
            controller.resume();
            assertEquals("申请相机权限（未授权）", button.getText().toString());
        } finally {
            BoxApp.ready = false;
        }
    }

    @Test public void grantedCameraButtonDoesNotRequestPermissionAgain() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(CAMERA);
        BoxApp.ready = true;
        try (var controller = Robolectric.buildActivity(BoxActivity.class)) {
            BoxActivity activity = controller.setup().get();
            findText(activity, "相机权限：已授权").performClick();
            assertNull(shadowOf(activity).getLastRequestedPermission());
            assertEquals("已获得相机权限", ShadowToast.getTextOfLatestToast());
        } finally {
            BoxApp.ready = false;
        }
    }

    @Test public void onlyPermanentCameraDenialOffersHostSettings() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(CAMERA);
        BoxApp.ready = true;
        try (var controller = Robolectric.buildActivity(BoxActivity.class)) {
            BoxActivity activity = controller.setup().get();
            String[] permissions = {CAMERA};
            int[] denied = {PackageManager.PERMISSION_DENIED};
            shadowOf(pm).setShouldShowRequestPermissionRationale(CAMERA, true);
            activity.onRequestPermissionsResult(13, permissions, denied);
            assertEquals("未授予相机权限", ShadowToast.getTextOfLatestToast());
            assertNull(ShadowAlertDialog.getLatestAlertDialog());
            shadowOf(pm).setShouldShowRequestPermissionRationale(CAMERA, false);
            activity.onRequestPermissionsResult(11, permissions, denied);
            assertNull(ShadowAlertDialog.getLatestAlertDialog());
            activity.onRequestPermissionsResult(13, permissions, denied);
            AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull(dialog);
            TextView message = dialog.findViewById(android.R.id.message);
            assertEquals("未授予相机权限，请前往系统应用权限设置手动开启「相机」权限。", message.getText().toString());
            assertEquals("取消", dialog.getButton(AlertDialog.BUTTON_NEGATIVE).getText().toString());
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            Intent settings = shadowOf(activity).getNextStartedActivity();
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.getAction());
            assertEquals("package:" + activity.getPackageName(), settings.getDataString());
        } finally {
            BoxApp.ready = false;
        }
    }

    private ResolveInfo launcher(String pkg, String appLabel, String activityLabel) {
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = pkg;
        app.name = pkg + ".App";
        app.nonLocalizedLabel = appLabel;
        app.flags = ApplicationInfo.FLAG_INSTALLED;
        ActivityInfo activity = new ActivityInfo();
        activity.applicationInfo = app;
        activity.packageName = pkg;
        activity.name = pkg + ".MainActivity";
        activity.nonLocalizedLabel = activityLabel;
        activity.exported = true;
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = activity;
        return info;
    }

    private void register(ResolveInfo... launchers) {
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : launchers) shadowOf(pm).addResolveInfoForIntent(main, info);
    }

    @Test public void pickerShowsOnlyCleanNamesAndPrefersTheApplicationLabel() {
        register(launcher(PKG, "  随手\n记  ", "打开笔记"));
        List<Candidate> apps = BoxActivity.installedCandidates(context);
        assertEquals(List.of(new Candidate(PKG, "随手 记")), apps);
        assertArrayEquals(new String[]{"随手 记"}, BoxActivity.candidateLabels(apps));
    }

    @Test public void launcherLabelReplacesMissingBlankPackageAndApplicationClassLabels() {
        ResolveInfo info = launcher(PKG, null, "  记事本  ");
        ApplicationInfo app = info.activityInfo.applicationInfo;
        for (String label : new String[]{null, " \n", PKG, app.name}) {
            app.nonLocalizedLabel = label;
            assertEquals("记事本", BoxActivity.resolveLabel(pm, info));
        }
    }

    @Test public void failureLoadingApplicationResourcesStillAllowsLauncherLabel() {
        ResolveInfo info = launcher(PKG, null, "Notes");
        info.activityInfo.applicationInfo = new ApplicationInfo(info.activityInfo.applicationInfo) {
            @Override public CharSequence loadLabel(PackageManager manager) {
                throw new IllegalStateException("Resource unavailable");
            }
        };
        assertEquals("Notes", BoxActivity.resolveLabel(pm, info));
    }

    @Test public void launcherClassNameFallsThroughToFreshApplicationInfo() {
        PackageInfo installed = new PackageInfo();
        installed.packageName = PKG;
        installed.applicationInfo = launcher(PKG, "Installed name", null).activityInfo.applicationInfo;
        shadowOf(pm).installPackage(installed);
        ResolveInfo stale = launcher(PKG, PKG, null);
        stale.nonLocalizedLabel = stale.activityInfo.name;
        assertEquals("Installed name", BoxActivity.resolveLabel(pm, stale));
    }

    @Test public void missingInstalledPackageFallsThroughToArchiveWithBothSourcePaths() {
        String path = "/data/app/notes/base.apk";
        ResolveInfo info = launcher(PKG, PKG, PKG);
        info.activityInfo.applicationInfo.sourceDir = path;
        PackageInfo archive = new PackageInfo();
        archive.packageName = PKG;
        archive.applicationInfo = launcher(PKG, "Archive name", null).activityInfo.applicationInfo;
        shadowOf(pm).setPackageArchiveInfo(path, archive);

        assertEquals("Archive name", BoxActivity.resolveLabel(pm, info));
        assertEquals(path, archive.applicationInfo.sourceDir);
        assertEquals(path, archive.applicationInfo.publicSourceDir);
    }

    @Test public void unresolvedLabelsFallBackToPackageWithoutLeakingClassNames() {
        ResolveInfo info = launcher(PKG, null, null);
        for (String label : new String[]{null, PKG, info.activityInfo.name, info.activityInfo.applicationInfo.name}) {
            info.nonLocalizedLabel = label;
            assertEquals(PKG, BoxActivity.resolveLabel(pm, info));
        }
    }

    @Test public void missingMetadataAndPackageManagerAreSafe() {
        assertEquals("", BoxActivity.resolveLabel(pm, null));
        ResolveInfo info = new ResolveInfo();
        assertEquals("", BoxActivity.resolveLabel(pm, info));
        info.activityInfo = new ActivityInfo();
        assertEquals("", BoxActivity.resolveLabel(pm, info));
        info.activityInfo.applicationInfo = new ApplicationInfo();
        assertEquals("", BoxActivity.resolveLabel(null, info));
        assertEquals(PKG, BoxActivity.resolveLabel(null, launcher(PKG, "Notes", null)));
    }

    @Test public void duplicateLaunchersPreferARealNameInEitherOrder() {
        ResolveInfo unnamed = launcher(PKG, PKG, PKG);
        ResolveInfo named = launcher(PKG, null, "Notes");
        named.activityInfo.name = PKG + ".OtherActivity";
        String other = "com.example.maps";
        ResolveInfo first = launcher(other, "Maps", null);
        ResolveInfo last = launcher(other, other, other);
        last.activityInfo.name = other + ".OtherActivity";
        unnamed.priority = first.priority = 10;
        register(unnamed, named, first, last);
        assertEquals(List.of(new Candidate(other, "Maps"), new Candidate(PKG, "Notes")),
            BoxActivity.installedCandidates(context));
    }

    @Test public void filtersSystemReservedSplitAndPreviouslyImportedPackages() {
        ResolveInfo system = launcher("com.example.system", "System", null);
        system.activityInfo.applicationInfo.flags |= ApplicationInfo.FLAG_SYSTEM;
        ResolveInfo updated = launcher("com.example.updated", "Updated", null);
        updated.activityInfo.applicationInfo.flags |= ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
        ResolveInfo split = launcher("com.example.split", "Split", null);
        split.activityInfo.applicationInfo.splitSourceDirs = new String[]{"/config.apk"};
        ResolveInfo single = launcher(PKG, "Notes", null);
        single.activityInfo.applicationInfo.splitSourceDirs = new String[0];
        Container.imports(context).edit().putString("com.example.saved", "Saved").apply();
        register(system, updated, split, single, launcher("dev.waypoint.mock", "Host", null),
            launcher("dev.waypoint.box", "Box", null), launcher("dev.waypoint.probe", "Meter", null),
            launcher("com.example.saved", "Saved", null));
        assertEquals(List.of(new Candidate(PKG, "Notes")), BoxActivity.installedCandidates(context));
    }

    @Test public void localeSortKeepsEqualNamesSelectableInPackageOrder() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMAN);
            register(launcher("com.example.z", "Zebra", null), launcher("com.example.b", "Äpfel", null),
                launcher("com.example.a", "Äpfel", null));
            List<Candidate> apps = BoxActivity.installedCandidates(context);
            assertArrayEquals(new String[]{"Äpfel", "Äpfel", "Zebra"}, BoxActivity.candidateLabels(apps));
            assertEquals("com.example.a", apps.get(0).pkg());
            assertEquals("com.example.b", apps.get(1).pkg());
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test public void cleanHandlesNullControlsFormattingAndLengthLimit() {
        assertEquals("", BoxActivity.clean(null));
        assertEquals("", BoxActivity.clean(" \n\u200b\t"));
        assertEquals("A B C D", BoxActivity.clean("  A\nB\u202eC\tD  "));
        assertEquals("x".repeat(64), BoxActivity.clean("x".repeat(65)));
    }

    private TextView findText(BoxActivity activity, String expected) {
        ArrayList<View> matches = new ArrayList<>();
        View root = activity.findViewById(android.R.id.content);
        root.findViewsWithText(matches, expected, View.FIND_VIEWS_WITH_TEXT);
        for (View view : matches) {
            if (view instanceof TextView text && expected.contentEquals(text.getText())) return text;
        }
        throw new AssertionError("Missing text: " + expected);
    }

    private void assertConfirmation(String expected) {
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        try {
            TextView message = dialog.findViewById(android.R.id.message);
            assertEquals(expected, message.getText().toString());
        } finally {
            dialog.dismiss();
        }
    }

    @Test public void activeBannerCardAndRemovalUseTheCleanSavedName() {
        Container.imports(context).edit().putString(PKG, "  My\nNotes  ").apply();
        BoxApp.ready = true;
        PlaybackService.active = PKG;
        try (var controller = Robolectric.buildActivity(BoxActivity.class)) {
            BoxActivity activity = controller.setup().get();
            findText(activity, "正在同步  ·  My Notes");
            findText(activity, "My Notes");
            findText(activity, PKG);
            findText(activity, "移除").performClick();
            assertConfirmation("My Notes\n" + PKG + "\n沙盒内的应用数据将被删除。手机原应用不受影响。");
        } finally {
            PlaybackService.active = null;
            BoxApp.ready = false;
        }
    }

    @Test public void launchShowsNameAndPackageAndBlankNamesDoNotRepeatThePackage() {
        Intent session = new Intent(context, BoxActivity.class).setData(
            Uri.parse("content://dev.waypoint.mock.session/12341234-0000-0000-0000-000012345678"));
        BoxApp.ready = true;
        try {
            for (String name : new String[]{"Notes", " \n\u200b "}) {
                Container.imports(context).edit().putString(PKG, name).apply();
                try (var controller = Robolectric.buildActivity(BoxActivity.class, session)) {
                    BoxActivity activity = controller.setup().get();
                    findText(activity, "同步模拟并启动").performClick();
                    String identity = name.equals("Notes") ? "Notes\n" + PKG : PKG;
                    assertConfirmation(identity + "\n将重启该副本，向其提供本次模拟定位和步频。切换应用或断开模拟会停止正在同步的副本。");
                }
            }
        } finally {
            BoxApp.ready = false;
        }
    }

    @Test public void newSessionOnPreviouslyActiveAppOffersSyncAndLaunch() {
        Uri oldSession = Uri.parse("content://dev.waypoint.mock.session/11111111-0000-0000-0000-000012345678");
        Uri newSession = Uri.parse("content://dev.waypoint.mock.session/22222222-0000-0000-0000-000012345678");
        Container.imports(context).edit().putString(PKG, "Notes").commit();
        BoxApp.ready = true;
        PlaybackService.active = PKG;
        PlaybackService.activeSource = oldSession;
        try {
            try (var controller = Robolectric.buildActivity(BoxActivity.class,
                    new Intent(context, BoxActivity.class).setData(newSession))) {
                BoxActivity activity = controller.setup().get();
                findText(activity, "同步模拟并启动");
                findText(activity, "已收到新模拟会话，请点「同步模拟并启动」切换");
            }
            try (var controller = Robolectric.buildActivity(BoxActivity.class,
                    new Intent(context, BoxActivity.class).setData(oldSession))) {
                BoxActivity activity = controller.setup().get();
                findText(activity, "切回正在同步的副本");
            }
        } finally {
            PlaybackService.active = null;
            PlaybackService.activeSource = null;
            BoxApp.ready = false;
        }
    }

    @Test public void readImportedAppsReadsDiskXmlAndRespectsEmptyXml() throws Exception {
        java.io.File prefsDir = new java.io.File(context.getDataDir(), "shared_prefs");
        assertTrue(prefsDir.isDirectory() || prefsDir.mkdirs());
        java.io.File xml = new java.io.File(prefsDir, "imports.xml");
        try {
            Container.imports(context).edit().putString("com.example.stale", "Stale").commit();
            String content = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n" +
                "<map>\n" +
                "  <string name=\"com.example.b\">Beta</string>\n" +
                "  <string name=\"com.example.a\">Alpha</string>\n" +
                "  <string name=\"dev.waypoint.mock\">Host</string>\n" +
                "</map>\n";
            java.nio.file.Files.write(xml.toPath(), content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            List<String[]> apps = Container.readImportedApps(context);
            assertEquals(2, apps.size());
            assertArrayEquals(new String[]{"com.example.a", "Alpha"}, apps.get(0));
            assertArrayEquals(new String[]{"com.example.b", "Beta"}, apps.get(1));

            java.nio.file.Files.write(xml.toPath(),
                "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map />".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertTrue(Container.readImportedApps(context).isEmpty());
        } finally {
            xml.delete();
        }
    }
}
