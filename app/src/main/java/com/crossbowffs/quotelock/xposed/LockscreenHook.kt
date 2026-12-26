package com.crossbowffs.quotelock.xposed

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.crossbowffs.quotelock.consts.PREF_COMMON_FONT_STYLE_SOURCE_DEFAULT
import com.crossbowffs.quotelock.consts.PREF_COMMON_FONT_STYLE_TEXT_DEFAULT
import com.crossbowffs.quotelock.data.api.QuoteData
import com.crossbowffs.quotelock.data.api.TextFontStyle
import com.crossbowffs.quotelock.data.api.buildReadableSource
import com.crossbowffs.quotelock.data.api.getTypefaceStyle
import com.crossbowffs.quotelock.provider.ActionProvider
import com.crossbowffs.quotelock.utils.DpUtils
import com.crossbowffs.quotelock.utils.TypefaceUtils
import com.crossbowffs.quotelock.utils.Xlog
import com.crossbowffs.quotelock.utils.XposedUtils
import com.crossbowffs.quotelock.utils.getReflectionField
import com.crossbowffs.quotelock.utils.setReflectionField
import com.crossbowffs.remotepreferences.RemotePreferences
import de.robv.android.xposed.IXposedHookInitPackageResources
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_InitPackageResources
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File
import java.util.Locale

/**
 * Adapted for Android 17 (API 37) Compose/SceneContainer SystemUI
 * while keeping backward compatibility with legacy KeyguardStatusView SystemUI.
 *
 * Verified against SystemUI_17.apk (DEX 041, 3 DEX files / 41,680 classes).
 */
class LockscreenHook :
    IXposedHookZygoteInit,
    IXposedHookInitPackageResources,
    IXposedHookLoadPackage,
    SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        private val TAG = LockscreenHook::class.java.simpleName
        const val PACKAGE_SYSTEM_UI = "com.android.systemui"
        private const val LAYOUT_ANIMATION_DURATION = 500L

        private const val RES_LAYOUT_QUOTE_LAYOUT = "quote_layout"
        private const val RES_ID_QUOTE_CONTAINER = "quote_container"
        private const val RES_ID_QUOTE_TEXTVIEW = "quote_textview"
        private const val RES_ID_SOURCE_TEXTVIEW = "source_textview"
        private const val RES_ID_SOURCE_TAG_PLACEHOLDER = "source_tag_placeholder"
        private const val RES_ID_AUTHOR_TAG_PLACEHOLDER = "author_tag_placeholder"
        private const val RES_ID_PROVIDER_TAG_PLACEHOLDER = "provider_tag_placeholder"
        private const val RES_ID_UID_TAG_PLACEHOLDER = "uid_tag_placeholder"
        private const val RES_ID_EXTRA_TAG_PLACEHOLDER = "extra_tag_placeholder"
        private const val RES_ID_ACTION_CONTAINER = "action_container"
        private const val RES_ID_REFRESH_IMAGE_VIEW = "refresh_image_view"
        private const val RES_ID_REFRESH_ICON = "ic_round_refresh_24dp"
        private const val RES_ID_COLLECT_IMAGE_VIEW = "collect_image_view"
        private const val RES_ID_COLLECT_ICON = "anim_star"
        private const val RES_ID_OP_AOD_CONTAINER = "op_aod_system_info_container"

        private const val PREF_AUTHORITY = "com.yubyf.quotelockx.preferences"
        private const val ACTION_URI = "content://com.yubyf.quotelockx.action"

        // Tag on wrapper LinearLayout to avoid double-injection on recomposition/rebuild
        private const val QUOTE_ROOT_TAG = "quotelockx_quote_root"

        // Verified Android 17 SystemUI targets
        private const val CLASS_SMARTSPACE_CONTROLLER =
            "com.android.systemui.statusbar.lockscreen.LockscreenSmartspaceController"
        private const val CLASS_BC_SMARTSPACE_DATA_PLUGIN =
            "com.android.systemui.plugins.BcSmartspaceDataPlugin"
        private const val CLASS_BC_SMARTSPACE_CONFIG_PLUGIN =
            "com.android.systemui.plugins.BcSmartspaceConfigPlugin"
        private const val CLASS_BC_SMARTSPACE_VIEW =
            "com.google.android.systemui.smartspace.BcSmartspaceView"
        private const val CLASS_KEYGUARD_SLICE_VIEW =
            "com.android.keyguard.KeyguardSliceView"
        private const val CLASS_KEYGUARD_TOUCH_HANDLING_INTERACTOR =
            "com.android.systemui.keyguard.domain.interactor.KeyguardTouchHandlingInteractor"

        // Legacy targets (removed or emptied in Android 17 SystemUI)
        private const val CLASS_KEYGUARD_STATUS_VIEW =
            "com.android.keyguard.KeyguardStatusView"
        private const val CLASS_PANEL_VIEW =
            "com.android.systemui.statusbar.phone.PanelView"
        private const val CLASS_PANEL_VIEW_CONTROLLER =
            "com.android.systemui.statusbar.phone.PanelViewController"
        private const val CLASS_CLOCK_POSITION_ALGORITHM =
            "com.android.systemui.statusbar.phone.KeyguardClockPositionAlgorithm"
        private const val CLASS_OP_CLOCK_VIEW_CTRL =
            "com.oneplus.aod.OpClockViewCtrl"

        private const val SMARTSPACE_UI_ID_GENERAL = "general_view"

        @Volatile
        private var sModulePath: String = ""
        private lateinit var sModuleRes: XSafeModuleResources
    }

    private var mQuoteRootView: View? = null
    private lateinit var mQuoteContainer: LinearLayout
    private lateinit var mQuoteTextView: TextView
    private lateinit var mSourceTextView: TextView
    private lateinit var mSourceTagPlaceholder: View
    private lateinit var mAuthorTagPlaceholder: View
    private lateinit var mProviderTagPlaceholder: View
    private lateinit var mUidTagPlaceholder: View
    private lateinit var mExtraTagPlaceholder: View
    private lateinit var mActionContainer: LinearLayout
    private lateinit var mRefreshImageView: ImageView
    private lateinit var mCollectImageView: ImageView

    private var mAodQuoteContainer: LinearLayout? = null
    private var mAodQuoteTextView: TextView? = null
    private var mAodSourceTextView: TextView? = null
    private var mAodHandler: Handler? = null
    private var mDisplayOnAod: Boolean = false
    private var mCurrentDozeAmount: Float = 0f

    private var mCommonPrefs: RemotePreferences? = null
    private var mQuotePrefs: RemotePreferences? = null
    private var mLayoutTranslation: Float = -112f
    private lateinit var quotesGeneratedByConfiguration: Set<String>
    private val typefaceCache = HashMap<String, Typeface>()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        sModulePath = startupParam.modulePath
    }

    override fun handleInitPackageResources(
        resparam: XC_InitPackageResources.InitPackageResourcesParam
    ) {
        sModuleRes = XSafeModuleResources.createInstance(sModulePath, resparam.res)
        if (resparam.packageName == PACKAGE_SYSTEM_UI && !::quotesGeneratedByConfiguration.isInitialized) {
            val oldLocale = resparam.res.configuration.locale
            val oldLocales: LocaleList? = if (Build.VERSION.SDK_INT >= 24) {
                resparam.res.configuration.locales
            } else null

            val locales = arrayOf(
                Locale.ENGLISH,
                Locale.SIMPLIFIED_CHINESE,
                Locale.TRADITIONAL_CHINESE
            )
            val collected = ArrayList<String>()
            for (locale in locales) {
                resparam.res.configuration.setLocale(locale)
                val localizedRes = XSafeModuleResources.createInstance(sModulePath, resparam.res)
                collected.addAll(
                    listOf(
                        localizedRes.getString("open_quotelock_app_line1"),
                        localizedRes.getString("open_quotelock_app_line2"),
                        localizedRes.getString("module_custom_setup_line1"),
                        localizedRes.getString("module_custom_setup_line2"),
                        localizedRes.getString("module_collections_setup_line1"),
                        localizedRes.getString("module_collections_setup_line2"),
                        localizedRes.getString("module_openai_setup_line1"),
                        localizedRes.getString("module_openai_setup_line2"),
                    )
                )
            }
            quotesGeneratedByConfiguration = collected.toSet()

            if (Build.VERSION.SDK_INT >= 24 && oldLocales != null) {
                resparam.res.configuration.setLocales(oldLocales)
            } else {
                resparam.res.configuration.setLocale(oldLocale)
            }
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != PACKAGE_SYSTEM_UI) return

        val hookedModernLayout = hookAndroid17SmartspaceLayout(lpparam)
        if (!hookedModernLayout) {
            // Fallback for older View-based SystemUI (< Android 15/16/17 Flexiglass)
            runCatching { hookLockscreenLayout(lpparam) }
                .onFailure { Xlog.e(TAG, "Legacy KeyguardStatusView hook unavailable", it) }
        } else {
            // Also handle the case where Smartspace is disabled in Android 17 (SliceElement fallback)
            hookKeyguardSliceViewFallback(lpparam)
            hookBcSmartspaceDoze(lpparam)
        }

        hookLockscreenClick(lpparam)

        if (XposedUtils.isAodHookAvailable()) {
            hookAodLayout(lpparam)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            hookKeyguardClockPositionAlgorithm(lpparam)
        }
        Xlog.i(TAG, "QuoteLockX Xposed module initialized! (modernSmartspace=$hookedModernLayout)")
    }

    /**
     * [NEW - Android 17]
     * Replaces removed KeyguardStatusView#onFinishInflate().
     *
     * SmartspaceElementProvider$CardsElement calls:
     *   LockscreenSmartspaceController#buildView("general_view", context, plugin, configPlugin, isLargeClock)
     * and only uses the return value as android.view.View (never casts to BcSmartspaceView).
     * The original BcSmartspaceView stays registered in smartspaceViews / viewBindings / stateChangeListener.
     *
     * We wrap the returned BcSmartspaceView and our inflated quote_layout inside a vertical LinearLayout,
     * so Compose LookaheadAndroidView measures the combined height naturally (no overlap, no margin hack needed).
     */
    private fun hookAndroid17SmartspaceLayout(
        lpparam: XC_LoadPackage.LoadPackageParam
    ): Boolean {
        return runCatching {
            val controllerClass = XposedHelpers.findClass(CLASS_SMARTSPACE_CONTROLLER, lpparam.classLoader)
            val dataPluginClass = XposedHelpers.findClass(CLASS_BC_SMARTSPACE_DATA_PLUGIN, lpparam.classLoader)
            val configPluginClass = XposedHelpers.findClass(CLASS_BC_SMARTSPACE_CONFIG_PLUGIN, lpparam.classLoader)

            XposedHelpers.findAndHookMethod(
                controllerClass,
                "buildView",
                String::class.java,
                Context::class.java,
                dataPluginClass,
                configPluginClass,
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val uiId = param.args[0] as? String ?: return
                        if (uiId != SMARTSPACE_UI_ID_GENERAL) return

                        val originalView = param.result as? View ?: return
                        val context = (param.args[1] as? Context) ?: originalView.context

                        Xlog.i(TAG, "LockscreenSmartspaceController#buildView(general_view) called, wrapping with quote_layout...")

                        // Avoid wrapping twice if called on an already-wrapped view
                        if (originalView.tag == QUOTE_ROOT_TAG) return

                        val quoteView = inflateAndBindQuoteView(context) ?: return

                        val wrapper = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            clipChildren = false
                            clipToPadding = false
                            tag = QUOTE_ROOT_TAG
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                        }
                        (originalView.parent as? ViewGroup)?.removeView(originalView)
                        wrapper.addView(
                            originalView,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                        )
                        wrapper.addView(
                            quoteView,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                        )

                        param.result = wrapper
                        registerPrefsAndRefresh(context.applicationContext ?: context)
                    }
                }
            )
            true
        }.onFailure {
            Xlog.d(TAG, "LockscreenSmartspaceController#buildView not found, will try legacy hook", it)
        }.getOrDefault(false)
    }

    /**
     * [NEW - Android 17 Fallback]
     * When Smartspace is disabled, SmartspaceElementProvider$SliceElement renders
     * com.android.keyguard.KeyguardSliceView (extends vertical LinearLayout).
     */
    private fun hookKeyguardSliceViewFallback(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                CLASS_KEYGUARD_SLICE_VIEW,
                lpparam.classLoader,
                "onFinishInflate",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val sliceView = param.thisObject as? LinearLayout ?: return
                        if (sliceView.findViewWithTag<View>(QUOTE_ROOT_TAG) != null) return
                        // If Smartspace already attached our quote view and it's active, skip
                        val existingRoot = mQuoteRootView
                        if (existingRoot != null && existingRoot.isAttachedToWindow) return

                        Xlog.i(TAG, "KeyguardSliceView#onFinishInflate() fallback, injecting quote_layout...")
                        val context = sliceView.context
                        val quoteView = inflateAndBindQuoteView(context) ?: return
                        quoteView.tag = QUOTE_ROOT_TAG
                        sliceView.addView(quoteView)
                        registerPrefsAndRefresh(context.applicationContext ?: context)
                    }
                }
            )
        }.onFailure {
            Xlog.e(TAG, "Failed to hook KeyguardSliceView#onFinishInflate()", it)
        }
    }

    /**
     * [NEW - Android 17 AOD Support]
     * Pixel Android 17 shares BcSmartspaceView between Lockscreen and AOD.
     * Respect pref_common_display_on_aod by hiding/showing our quote view based on dozeAmount.
     */
    private fun hookBcSmartspaceDoze(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                CLASS_BC_SMARTSPACE_VIEW,
                lpparam.classLoader,
                "setDozeAmount",
                Float::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val dozeAmount = param.args[0] as? Float ?: return
                        mCurrentDozeAmount = dozeAmount
                        mainHandler.post { applyDozeVisibility(dozeAmount) }
                    }
                }
            )
        }.onFailure {
            Xlog.e(TAG, "Failed to hook BcSmartspaceView#setDozeAmount(float)", it)
        }
    }

    private fun applyDozeVisibility(dozeAmount: Float) {
        val root = mQuoteRootView ?: return
        if (!mDisplayOnAod && dozeAmount > 0.5f) {
            root.visibility = View.GONE
        } else {
            root.visibility = View.VISIBLE
            if (!mDisplayOnAod && dozeAmount > 0f) {
                root.alpha = (1f - dozeAmount * 2f).coerceIn(0f, 1f)
            } else {
                root.alpha = 1f
            }
        }
        // Reset action bar when entering AOD
        if (dozeAmount > 0.1f && ::mQuoteContainer.isInitialized && mQuoteContainer.translationX != 0f) {
            resetTranslationAnimator()
        }
    }

    /**
     * [LEGACY - Android < 17] Kept intact for older View-based SystemUI.
     */
    private fun hookLockscreenLayout(lpparam: XC_LoadPackage.LoadPackageParam) {
        XposedHelpers.findAndHookMethod(
            CLASS_KEYGUARD_STATUS_VIEW,
            lpparam.classLoader,
            "onFinishInflate",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    Xlog.i(TAG, "KeyguardStatusView#onFinishInflate() called, injecting views...")
                    val gridLayout = param.thisObject as GridLayout
                    if (gridLayout.childCount != 1) return
                    val container = gridLayout.getChildAt(0) as LinearLayout
                    val context = container.context
                    val quoteView = inflateAndBindQuoteView(context) ?: return
                    container.addView(quoteView)
                    registerPrefsAndRefresh(context)
                }
            }
        )
    }

    /**
     * [UPDATED - Android 17]
     * Replaces removed PanelView/PanelViewController#onEmptySpaceClick(float) with:
     *   KeyguardTouchHandlingInteractor#onClick(float, float)
     * Falls back to PanelViewController / PanelView on older SystemUI.
     */
    private fun hookLockscreenClick(lpparam: XC_LoadPackage.LoadPackageParam) {
        val modernHooked = runCatching {
            XposedHelpers.findAndHookMethod(
                CLASS_KEYGUARD_TOUCH_HANDLING_INTERACTOR,
                lpparam.classLoader,
                "onClick",
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        Xlog.i(TAG, "KeyguardTouchHandlingInteractor#onClick() called, reset QuoteContainer position...")
                        mainHandler.post { resetIfAttached() }
                    }
                }
            )
            true
        }.getOrDefault(false)

        if (modernHooked) return

        // Legacy fallback
        runCatching {
            val targetClass = if (Build.VERSION.SDK_INT < 30) CLASS_PANEL_VIEW else CLASS_PANEL_VIEW_CONTROLLER
            XposedHelpers.findAndHookMethod(
                targetClass,
                lpparam.classLoader,
                "onEmptySpaceClick",
                Float::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        Xlog.i(TAG, "PanelViewController#onEmptySpaceClick() called, reset QuoteContainer position...")
                        resetIfAttached()
                    }
                }
            )
        }.onFailure {
            Xlog.e(TAG, "Failed to hook empty space click handler", it)
        }
    }

    private fun resetIfAttached() {
        if (::mQuoteContainer.isInitialized && mQuoteContainer.isAttachedToWindow) {
            resetTranslationAnimator()
        } else {
            Xlog.e(TAG, "QuoteContainer is empty or not attached to window")
        }
    }

    private fun hookAodLayout(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                CLASS_OP_CLOCK_VIEW_CTRL,
                lpparam.classLoader,
                "initViews",
                ViewGroup::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        Xlog.i(TAG, "com.oneplus.aod.OpClockViewCtrl#initViews() called, injecting views...")
                        mAodHandler = Handler(Looper.myLooper() ?: Looper.getMainLooper())
                        val root = param.args[0] as ViewGroup
                        val context = root.context
                        val id = context.resources.getIdentifier(
                            RES_ID_OP_AOD_CONTAINER, "id", PACKAGE_SYSTEM_UI
                        )
                        val opAodContainer = root.findViewById<LinearLayout>(id)
                        val view = try {
                            LayoutInflater.from(context)
                                .inflate(sModuleRes.getLayout(RES_LAYOUT_QUOTE_LAYOUT), null)
                        } catch (e: Resources.NotFoundException) {
                            Xlog.e(TAG, "Could not find quote layout, aborting", e)
                            return
                        }
                        opAodContainer.addView(view)
                        try {
                            mAodQuoteContainer = sModuleRes.findViewById(view, RES_ID_QUOTE_CONTAINER) as LinearLayout
                            mAodQuoteTextView = sModuleRes.findViewById(view, RES_ID_QUOTE_TEXTVIEW) as TextView
                            mAodSourceTextView = sModuleRes.findViewById(view, RES_ID_SOURCE_TEXTVIEW) as TextView
                            val actionContainer = sModuleRes.findViewById(view, RES_ID_ACTION_CONTAINER) as LinearLayout
                            actionContainer.visibility = View.GONE
                        } catch (e: Resources.NotFoundException) {
                            Xlog.e(TAG, "Could not find text views, aborting", e)
                        }
                    }
                }
            )
        }.onFailure {
            Xlog.e(TAG, "Failed to hook com.oneplus.aod.OpClockViewCtrl#initViews()", it)
        }
    }

    /**
     * [UPDATED - Safe on Android 17]
     * In Android 17 SystemUI, KeyguardClockPositionAlgorithm is an empty stub (0 fields, 0 methods)
     * because Compose handles layout measurement automatically. runCatching safely skips it.
     */
    private fun hookKeyguardClockPositionAlgorithm(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                CLASS_CLOCK_POSITION_ALGORITHM,
                lpparam.classLoader,
                "loadDimens",
                "android.content.res.Resources",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val self = param.thisObject ?: return
                        val margin = self.getReflectionField("mStatusViewBottomMargin") as? Int ?: return
                        self.setReflectionField(
                            "mStatusViewBottomMargin",
                            margin + DpUtils.dp2px(28f).toInt()
                        )
                    }
                }
            )
        }.onFailure {
            Xlog.d(TAG, "KeyguardClockPositionAlgorithm#loadDimens unavailable (expected on Android 17)", it)
        }
    }

    /**
     * Shared inflation + binding logic reused by Android 17 Smartspace wrapper,
     * KeyguardSliceView fallback, and legacy KeyguardStatusView hook.
     */
    private fun inflateAndBindQuoteView(context: Context): View? {
        val view = try {
            LayoutInflater.from(context).inflate(sModuleRes.getLayout(RES_LAYOUT_QUOTE_LAYOUT), null)
        } catch (e: Resources.NotFoundException) {
            Xlog.e(TAG, "Could not find quote layout, aborting", e)
            return null
        }

        // Detach previous root if re-inflating
        (mQuoteRootView?.parent as? ViewGroup)?.removeView(mQuoteRootView)
        mQuoteRootView = view

        try {
            mQuoteContainer = sModuleRes.findViewById(view, RES_ID_QUOTE_CONTAINER) as LinearLayout
            mQuoteTextView = sModuleRes.findViewById(view, RES_ID_QUOTE_TEXTVIEW) as TextView
            mSourceTextView = sModuleRes.findViewById(view, RES_ID_SOURCE_TEXTVIEW) as TextView
            mSourceTagPlaceholder = sModuleRes.findViewById(view, RES_ID_SOURCE_TAG_PLACEHOLDER)
            mAuthorTagPlaceholder = sModuleRes.findViewById(view, RES_ID_AUTHOR_TAG_PLACEHOLDER)
            mProviderTagPlaceholder = sModuleRes.findViewById(view, RES_ID_PROVIDER_TAG_PLACEHOLDER)
            mUidTagPlaceholder = sModuleRes.findViewById(view, RES_ID_UID_TAG_PLACEHOLDER)
            mExtraTagPlaceholder = sModuleRes.findViewById(view, RES_ID_EXTRA_TAG_PLACEHOLDER)
            mActionContainer = sModuleRes.findViewById(view, RES_ID_ACTION_CONTAINER) as LinearLayout

            mRefreshImageView = sModuleRes.findViewById(view, RES_ID_REFRESH_IMAGE_VIEW) as ImageView
            mRefreshImageView.setImageDrawable(sModuleRes.getDrawable(RES_ID_REFRESH_ICON))

            mCollectImageView = sModuleRes.findViewById(view, RES_ID_COLLECT_IMAGE_VIEW) as ImageView
            mCollectImageView.setImageDrawable(sModuleRes.getDrawable(RES_ID_COLLECT_ICON))
        } catch (e: Resources.NotFoundException) {
            Xlog.e(TAG, "Could not find text views, aborting", e)
            return null
        }

        mQuoteContainer.setOnLongClickListener {
            Xlog.d(TAG, "QuoteContainer onLongClick")
            if (mQuoteContainer.translationX == 0f) setTranslationAnimator()
            else resetTranslationAnimator()
            true
        }
        mRefreshImageView.setOnClickListener { v ->
            setRefreshAnimator()
            refreshQuoteRemote(v.context)
        }
        mCollectImageView.setOnClickListener { v ->
            if (v.isSelected) deleteCollectedQuoteRemote(v.context)
            else collectQuoteRemote(v.context)
        }

        return view
    }

    private fun registerPrefsAndRefresh(context: Context) {
        Xlog.i(TAG, "View injection complete, registering preferences...")
        if (mCommonPrefs == null) {
            mCommonPrefs = RemotePreferences(context, PREF_AUTHORITY, "common").also {
                it.registerOnSharedPreferenceChangeListener(this)
            }
        }
        if (mQuotePrefs == null) {
            mQuotePrefs = RemotePreferences(context, PREF_AUTHORITY, "quotes").also {
                it.registerOnSharedPreferenceChangeListener(this)
            }
        }
        Xlog.i(TAG, "Preferences registered, performing initial refresh...")
        refreshLockscreenQuote()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String) {
        mainHandler.post {
            if (key != "pref_quotes_collection_state") {
                resetTranslationAnimator()
            }
            refreshLockscreenQuote()
            applyDozeVisibility(mCurrentDozeAmount)
        }
        mAodHandler?.post { refreshAodQuote() }
    }

    private fun refreshLockscreenQuote() {
        val quotePrefs = mQuotePrefs ?: return
        val commonPrefs = mCommonPrefs ?: return
        if (!::mQuoteContainer.isInitialized) return

        mDisplayOnAod = commonPrefs.getBoolean("pref_common_display_on_aod", false)

        val quoteData = quotePrefs.getString("pref_quotes_contents", null)
            ?.let { QuoteData.fromByteString(it) }
            ?: QuoteData()

        val text = quoteData.quoteText
        val source = quoteData.quoteSource
        val author = quoteData.quoteAuthor
        val generated = isQuoteGeneratedByApp(text, source, author)

        if (generated) {
            mCollectImageView.visibility = View.GONE
            mLayoutTranslation = -65f
        } else {
            mCollectImageView.visibility = View.VISIBLE
            mLayoutTranslation = -113f
        }

        val collected = quotePrefs.getBoolean("pref_quotes_collection_state", false)
        val displayText: String
        val displaySource: String
        if (text.isBlank()) {
            displayText = try { sModuleRes.getString("open_quotelock_app_line1") } catch (_: Resources.NotFoundException) { "" }
            displaySource = try { sModuleRes.getString("open_quotelock_app_line2") } catch (_: Resources.NotFoundException) { "" }
        } else {
            displayText = text
            displaySource = buildReadableSource(source, author, !generated)
        }

        val actionLp = mActionContainer.layoutParams as RelativeLayout.LayoutParams
        actionLp.rightMargin = DpUtils.dp2px(mLayoutTranslation + 16f).toInt()
        mActionContainer.layoutParams = actionLp

        mQuoteTextView.text = displayText
        mSourceTextView.text = displaySource
        mSourceTagPlaceholder.tag = source
        mAuthorTagPlaceholder.tag = author
        mProviderTagPlaceholder.tag = quoteData.provider
        mUidTagPlaceholder.tag = quoteData.uid
        mExtraTagPlaceholder.tag = quoteData.extra

        val stateAttr = intArrayOf(android.R.attr.state_checked * if (collected) 1 else -1)
        mCollectImageView.isSelected = collected
        mCollectImageView.setImageState(stateAttr, true)
        mSourceTextView.visibility = if (TextUtils.isEmpty(displaySource)) View.GONE else View.VISIBLE

        val paddingTop = commonPrefs.getString("pref_common_padding_top", "8")!!.toInt()
        val paddingBottom = commonPrefs.getString("pref_common_padding_bottom", "8")!!.toInt()
        mQuoteContainer.setPadding(
            mQuoteContainer.paddingStart,
            DpUtils.dp2px(paddingTop).toInt(),
            mQuoteContainer.paddingEnd,
            DpUtils.dp2px(paddingBottom).toInt()
        )

        val quoteSpacing = commonPrefs.getString("pref_common_quote_spacing", "0")!!.toInt()
        (mSourceTextView.layoutParams as LinearLayout.LayoutParams).topMargin =
            DpUtils.dp2px(quoteSpacing).toInt()

        val textSize = commonPrefs.getString("pref_common_font_size_text", "20")!!.toFloat()
        val sourceSize = commonPrefs.getString("pref_common_font_size_source", "18")!!.toFloat()
        mQuoteTextView.textSize = textSize
        mSourceTextView.textSize = sourceSize

        val textFontStyle = commonPrefs.getString("pref_common_font_style_group_text", null)
            ?.let { TextFontStyle.fromByteString(it) } ?: PREF_COMMON_FONT_STYLE_TEXT_DEFAULT
        val sourceFontStyle = commonPrefs.getString("pref_common_font_style_group_source", null)
            ?.let { TextFontStyle.fromByteString(it) } ?: PREF_COMMON_FONT_STYLE_SOURCE_DEFAULT

        mQuoteTextView.setTypeface(loadTypeface(textFontStyle), textFontStyle.getTypefaceStyle())
        mSourceTextView.setTypeface(loadTypeface(sourceFontStyle), sourceFontStyle.getTypefaceStyle())
    }

    private fun refreshAodQuote() {
        val commonPrefs = mCommonPrefs ?: return
        val quotePrefs = mQuotePrefs ?: return
        mDisplayOnAod = commonPrefs.getBoolean("pref_common_display_on_aod", false)
        val container = mAodQuoteContainer ?: return
        val quoteTv = mAodQuoteTextView ?: return
        val sourceTv = mAodSourceTextView ?: return

        if (!mDisplayOnAod) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        // Same binding logic as original refreshAodQuote()
        val quoteData = quotePrefs.getString("pref_quotes_contents", null)
            ?.let { QuoteData.fromByteString(it) } ?: QuoteData()
        val text = quoteData.quoteText
        val source = quoteData.quoteSource
        val author = quoteData.quoteAuthor
        if (text.isBlank()) {
            quoteTv.text = try { sModuleRes.getString("open_quotelock_app_line1") } catch (_: Resources.NotFoundException) { "" }
            sourceTv.text = try { sModuleRes.getString("open_quotelock_app_line2") } catch (_: Resources.NotFoundException) { "" }
        } else {
            quoteTv.text = text
            sourceTv.text = buildReadableSource(source, author, !isQuoteGeneratedByApp(text, source, author))
        }
        sourceTv.visibility = if (TextUtils.isEmpty(sourceTv.text)) View.GONE else View.VISIBLE
    }

    private fun isQuoteGeneratedByApp(text: String?, source: String?, author: String?): Boolean {
        if (text.isNullOrBlank()) return true
        return quotesGeneratedByConfiguration.contains(text) ||
            quotesGeneratedByConfiguration.contains(source) ||
            quotesGeneratedByConfiguration.contains(author)
    }

    private fun setTranslationAnimator() {
        val tx = DpUtils.dp2px(mLayoutTranslation)
        mQuoteContainer.animate()
            .translationX(tx)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setDuration(LAYOUT_ANIMATION_DURATION)
            .start()
        mActionContainer.animate()
            .translationX(tx)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setDuration(LAYOUT_ANIMATION_DURATION)
            .start()
    }

    private fun resetTranslationAnimator() {
        if (!::mQuoteContainer.isInitialized) return
        resetRefreshAnimator()
        mQuoteContainer.animate().cancel()
        mActionContainer.animate().cancel()
        mQuoteContainer.animate()
            .translationX(0f)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setDuration(LAYOUT_ANIMATION_DURATION)
            .start()
        mActionContainer.animate()
            .translationX(0f)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setDuration(LAYOUT_ANIMATION_DURATION)
            .start()
    }

    private fun setRefreshAnimator() {
        mRefreshImageView.rotation = 0f
        val loop = object : Runnable {
            override fun run() {
                mRefreshImageView.animate()
                    .rotationBy(360f)
                    .setInterpolator(LinearInterpolator())
                    .withEndAction(this)
                    .setDuration(LAYOUT_ANIMATION_DURATION)
                    .start()
            }
        }
        loop.run()
    }

    private fun resetRefreshAnimator() {
        mRefreshImageView.animate().cancel()
        if (mRefreshImageView.rotation > 0f) {
            val remain = 360f - (mRefreshImageView.rotation % 360f)
            mRefreshImageView.animate()
                .setDuration((remain * (LAYOUT_ANIMATION_DURATION / 360f)).toLong())
                .setInterpolator(DecelerateInterpolator())
                .rotationBy(remain)
                .withEndAction { mRefreshImageView.rotation = 0f }
                .start()
        }
    }

    private fun refreshQuoteRemote(context: Context) {
        val uri = android.net.Uri.parse(ACTION_URI).buildUpon().appendPath("refresh").build()
        context.contentResolver.query(uri, null, null, null, null)?.close()
    }

    private fun collectQuoteRemote(context: Context) {
        val uri = ActionProvider.CONTENT_URI.buildUpon().appendPath("collect").build()
        val values = android.content.ContentValues(6).apply {
            put("text", mQuoteTextView.text.toString())
            put("source", mSourceTagPlaceholder.tag?.toString() ?: "")
            put("author", mAuthorTagPlaceholder.tag?.toString() ?: "")
            put("provider", mProviderTagPlaceholder.tag?.toString() ?: "")
            put("uid", mUidTagPlaceholder.tag?.toString() ?: "")
            put("extra", mExtraTagPlaceholder.tag as? ByteArray)
        }
        val result = context.contentResolver.insert(uri, values)
        if (result?.lastPathSegment == "-1") resetTranslationAnimator()
    }

    private fun deleteCollectedQuoteRemote(context: Context) {
        val uid = mUidTagPlaceholder.tag?.toString() ?: ""
        val uri = ActionProvider.CONTENT_URI.buildUpon().appendPath("collect").build()
        val rows = context.contentResolver.delete(uri, "uid=?", arrayOf(uid))
        if (rows < 0) resetTranslationAnimator()
    }

    private fun loadTypeface(style: TextFontStyle): Typeface {
        return when (style.family) {
            "serif" -> Typeface.SERIF
            "system", "sans-serif" -> Typeface.SANS_SERIF
            else -> runCatching {
                val weight = if (style.supportVariableWeight) style.weight else FontWeight.Normal
                val slant = if (style.supportVariableSlant) FontStyle.Normal.value.toFloat() else style.italic
                val varSlant = if (style.supportVariableSlant) style.italic else 0f
                val cacheKey = "${style.family}&${weight.weight}&$slant&$varSlant"
                typefaceCache.getOrPut(cacheKey) {
                    if (Build.VERSION.SDK_INT >= 26) {
                        Typeface.Builder(File(style.family))
                            .setFontVariationSettings(
                                TypefaceUtils.getFontVariationSettings(weight, slant, varSlant)
                            )
                            .build()
                    } else {
                        Typeface.createFromFile(style.family)
                    }
                }
            }.getOrElse {
                Xlog.e(TAG, "Failed to load typeface: ${style.family}", it)
                Typeface.DEFAULT
            }
        }
    }
}
