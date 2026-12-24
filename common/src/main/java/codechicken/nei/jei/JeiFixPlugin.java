package codechicken.nei.jei;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides which of NEI's fixes for older JEI go in. Each only goes into a JEI that needs it:
 * <ul>
 * <li>IngredientSupplierBuilderMixin (recipe indexing): JEI versions that already skip render-only slots (15.71, 19.66,
 * 29.49, 30.44 and later, and NEI's built-in copy of JEI) have the class IgnoredIngredientSlotBuilder.</li>
 * <li>GrindstoneRecipeMakerMixin (disenchanting recipes): a grindstone category that handles them has the method
 * getDisplayInputs, which keeps the empty bottom slot in step with the others.</li>
 * <li>JeiStarterMixin, PluginCallerMixin and RecipeRegistrationMixin (background start of an installed JEI, only listed
 * for Minecraft 1.20.1): all three or none. They go in when NEI's built-in JEI isn't running and the installed JEI has
 * every class, method and field that NEI's starter (codechicken.nei.jei.start) uses, with the same signatures. NEI reads
 * its own compiled starter to find them, so the list can't fall behind the code.</li>
 * <li>RecipeManagerInternalMixin (recipe index built on several threads, only listed for Minecraft 1.20.1): goes into
 * NEI's built-in JEI and into an installed JEI that adds recipes the way JEI 15.75 does and has every class, method and
 * field that codechicken.nei.jei.start.ParallelIndex uses, found the same way as for the background start.</li>
 * <li>IngredientBlacklistMixin and EditModeConfigMixin (JEI's checks for hidden ingredients answer at once while nothing
 * is hidden): go into every JEI that keeps its hidden ingredients in the fields they read.</li>
 * <li>SpoutCategoryMixin (Create's spout recipes on several threads, only listed for Minecraft 1.20.1 and 1.21.1): always.
 * Without Create, or in a Create whose method has another form, nothing changes.</li>
 * </ul>
 * Classes are looked up without being loaded: as class files first, then through Mixin (the background start check
 * only reads class files, because asking Mixin for a class it is about to change could come back here).
 */
public final class JeiFixPlugin implements IMixinConfigPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(JeiFixPlugin.class);
    private static final String FIXED_INDEX_CLASS = "mezz.jei.library.gui.recipes.supplier.builder.IgnoredIngredientSlotBuilder";
    private static final String GRINDSTONE_CATEGORY = "mezz.jei.library.plugins.vanilla.grindstone.GrindstoneRecipeCategory";
    private static final String GRINDSTONE_FIX_METHOD = "getDisplayInputs";

    private static final String HOST_STARTER = "codechicken.nei.jeihost.HostStarter";
    private static final String JEASYNC_MOD = "dev.jeasync.JeAsyncMod";
    private static final String INSTALLED_STARTER = "codechicken.nei.jei.start.InstalledJeiStarter";
    private static final String STARTER_MIXIN = "codechicken.nei.jei.mixin.JeiStarterMixin";
    private static final String JEI_STARTER = "mezz.jei.library.startup.JeiStarter";
    private static final String PLUGIN_CALLER = "mezz.jei.library.load.PluginCaller";
    private static final String RECIPE_REGISTRATION = "mezz.jei.library.load.registration.RecipeRegistration";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String LOG_ERROR = "(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V";
    /** InstalledJeiStarter.PLUGIN_CALLER_HOOKED (named here so this class doesn't load that one). */
    private static final String PLUGIN_CALLER_HOOKED = "nei.jei.pluginCallerHooked";
    private static final String PARALLEL_INDEX = "codechicken.nei.jei.start.ParallelIndex";
    private static final String INDEX_MIXIN = "codechicken.nei.jei.mixin.RecipeManagerInternalMixin";
    private static final String RECIPE_MANAGER = "mezz.jei.library.recipes.RecipeManagerInternal";
    private static final String SUPPLIER_HELPER = "mezz/jei/library/util/IngredientSupplierHelper";
    private static final String SUPPLIER_DESC = "(Ljava/lang/Object;Lmezz/jei/api/recipe/category/IRecipeCategory;Lmezz/jei/api/runtime/IIngredientManager;Ljava/util/Set;)Lmezz/jei/library/ingredients/RecipeIngredientSupplier;";
    private static final String ADD_RECIPES_DESC = "(Lmezz/jei/api/recipe/RecipeType;Ljava/util/List;)V";
    private static Boolean backgroundStartFits;
    private static Boolean parallelIndexFits;

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".SpoutCategoryMixin")) {
            return true; // where recipes can't be split over threads, Create's own method runs
        }
        if (mixinClassName.endsWith(".IngredientBlacklistMixin") || mixinClassName.endsWith(".EditModeConfigMixin")) {
            return hasShadows(mixinClassName, targetClassName);
        }
        if (mixinClassName.endsWith(".GrindstoneRecipeMakerMixin")) {
            return grindstoneNeedsFix();
        }
        if (mixinClassName.endsWith(".JeiStarterMixin") || mixinClassName.endsWith(".PluginCallerMixin")
            || mixinClassName.endsWith(".RecipeRegistrationMixin")) {
            return backgroundStartFits();
        }
        if (mixinClassName.endsWith(".RecipeManagerInternalMixin")) {
            return parallelIndexFits();
        }
        if (mixinClassName.endsWith(".RecipeManagerMixin")) {
            return true; // only listens
        }
        return indexNeedsFix();
    }

    /** Whether the target class exists and declares every field the mixin shadows. */
    private static boolean hasShadows(String mixinClassName, String targetClassName) {
        try {
            ClassNode target = readClass(targetClassName, 0);
            ClassNode mixin = readClass(mixinClassName, 0);
            return target != null && mixin != null && missingShadow(mixin, target, targetClassName) == null;
        } catch (Throwable e) {
            LOGGER.warn("NEI could not read {}, so JEI is left as it is there", targetClassName, e);
            return false;
        }
    }

    private static boolean indexNeedsFix() {
        try {
            if (classBytes(FIXED_INDEX_CLASS) != null || classNode(FIXED_INDEX_CLASS) != null) {
                return false;
            }
            LOGGER.info("NEI: this JEI indexes every fuel for each furnace recipe. NEI skips those render-only slots while it indexes, as JEI 15.71 and later do");
            return true;
        } catch (Throwable e) {
            LOGGER.warn("NEI could not tell whether this JEI needs its indexing fix, so JEI is left as it is", e);
            return false;
        }
    }

    private static boolean grindstoneNeedsFix() {
        try {
            byte[] bytes = classBytes(GRINDSTONE_CATEGORY);
            boolean fixed;
            if (bytes != null) {
                fixed = new String(bytes, StandardCharsets.ISO_8859_1).contains(GRINDSTONE_FIX_METHOD);
            } else {
                ClassNode node = classNode(GRINDSTONE_CATEGORY);
                if (node == null) {
                    return false;
                }
                fixed = false;
                for (MethodNode method : node.methods) {
                    fixed |= GRINDSTONE_FIX_METHOD.equals(method.name);
                }
            }
            if (fixed) {
                return false;
            }
            LOGGER.info("NEI: this JEI's grindstone category fails on every disenchanting recipe, so NEI skips making them. The repair recipes stay");
            return true;
        } catch (Throwable e) {
            LOGGER.warn("NEI could not tell whether this JEI's grindstone recipes work, so JEI is left as it is", e);
            return false;
        }
    }

    private static synchronized boolean backgroundStartFits() {
        if (backgroundStartFits == null) {
            backgroundStartFits = checkBackgroundStart();
        }
        return backgroundStartFits;
    }

    private static boolean checkBackgroundStart() {
        try {
            if (classBytes(HOST_STARTER) != null || classBytes(JEI_STARTER) == null) {
                return false; // NEI's built-in JEI runs (it loads in the background already), or there is no JEI
            }
            if (classBytes(JEASYNC_MOD) != null) {
                LOGGER.info("NEI: jeasync is installed, so NEI leaves JEI's startup to jeasync");
                return false;
            }
            String missing = missingForBackgroundStart();
            if (missing != null) {
                LOGGER.info("NEI: this JEI starts differently from JEI 15.75 ({} is missing), so it loads its recipes on the client thread as usual", missing);
                return false;
            }
            LOGGER.info("NEI: this JEI can load its recipes in the background (NEI's option Load JEI in the Background)");
            return true;
        } catch (Throwable e) {
            LOGGER.warn("NEI could not tell whether this JEI can load in the background, so JEI is left as it is", e);
            return false;
        }
    }

    /** The first thing NEI's background start needs and the installed JEI lacks, or null if it has everything. */
    private static String missingForBackgroundStart() throws Exception {
        Map<String, ClassNode> jei = new HashMap<>();
        ClassNode starter = jeiClass(JEI_STARTER, jei);
        if (starter == null) {
            return JEI_STARTER;
        }
        ClassNode mixin = readClass(STARTER_MIXIN, 0);
        if (mixin == null) {
            return STARTER_MIXIN;
        }
        String shadow = missingShadow(mixin, starter, JEI_STARTER);
        if (shadow != null) {
            return shadow;
        }
        for (String method : new String[]{"start", "stop"}) {
            if (!declares(starter, method, "()V", true)) {
                return JEI_STARTER + "." + method + "()";
            }
        }
        if (!logsPluginErrors(readClass(PLUGIN_CALLER, 0))) {
            return PLUGIN_CALLER + ".callOnPlugins' error message";
        }
        ClassNode registration = jeiClass(RECIPE_REGISTRATION, jei);
        if (registration == null || !declares(registration, "addRecipes", ADD_RECIPES_DESC, true)) {
            return RECIPE_REGISTRATION + ".addRecipes";
        }
        return missingReferences(INSTALLED_STARTER, jei);
    }

    private static synchronized boolean parallelIndexFits() {
        if (parallelIndexFits == null) {
            parallelIndexFits = checkParallelIndex();
        }
        return parallelIndexFits;
    }

    private static boolean checkParallelIndex() {
        try {
            if (classBytes(PARALLEL_INDEX) == null) {
                return false; // this NEI build has no ParallelIndex
            }
            if (classBytes(HOST_STARTER) != null) {
                LOGGER.info("NEI: built-in JEI host indexes recipes lazily on several threads");
                return false;
            }
            if (classBytes(JEASYNC_MOD) != null) {
                LOGGER.info("NEI: jeasync is installed, so NEI leaves JEI's recipe indexing to jeasync");
                return false;
            }
            String missing = missingForParallelIndex();
            if (missing != null) {
                LOGGER.info("NEI: this JEI adds recipes differently from JEI 15.75 ({} is missing), so it builds its recipe index on one thread", missing);
                return false;
            }
            LOGGER.info("NEI: JEI's recipe index is built on several threads while NEI loads JEI");
            return true;
        } catch (Throwable e) {
            LOGGER.warn("NEI could not tell whether this JEI can build its recipe index on several threads, so JEI is left as it is", e);
            return false;
        }
    }

    /** The first thing ParallelIndex and its mixin need and this JEI lacks, or null if it has everything. */
    private static String missingForParallelIndex() throws Exception {
        ClassNode manager = readClass(RECIPE_MANAGER, 0);
        if (manager == null) {
            return RECIPE_MANAGER;
        }
        if (!declares(manager, "addRecipes", ADD_RECIPES_DESC, true)) {
            return RECIPE_MANAGER + ".addRecipes";
        }
        if (!addRecipeAsksHelper(manager)) {
            return RECIPE_MANAGER + ".addRecipe's call to IngredientSupplierHelper.getIngredientSupplier";
        }
        ClassNode mixin = readClass(INDEX_MIXIN, 0);
        if (mixin == null) {
            return INDEX_MIXIN;
        }
        String shadow = missingShadow(mixin, manager, RECIPE_MANAGER);
        if (shadow != null) {
            return shadow;
        }
        return missingReferences(PARALLEL_INDEX, new HashMap<>());
    }

    /** Whether RecipeManagerInternal.addRecipe works out ingredients with the call RecipeManagerInternalMixin replaces. */
    private static boolean addRecipeAsksHelper(ClassNode manager) {
        for (MethodNode method : manager.methods) {
            if (!method.name.equals("addRecipe")) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC
                    && call.owner.equals(SUPPLIER_HELPER) && call.name.equals("getIngredientSupplier")
                    && call.desc.equals(SUPPLIER_DESC)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The first @Shadow field of the mixin that the target class doesn't declare with the same type, or null. */
    private static String missingShadow(ClassNode mixin, ClassNode target, String targetName) {
        for (FieldNode field : mixin.fields) {
            if ((annotated(field.visibleAnnotations) || annotated(field.invisibleAnnotations))
                && !declares(target, field.name, field.desc, false)) {
                return targetName + "." + field.name;
            }
        }
        return null;
    }

    /**
     * The first JEI class, method or field that one of NEI's own classes (with its inner classes and lambdas) uses and
     * this JEI lacks, or null if it has everything.
     */
    private static String missingReferences(String ownClass, Map<String, ClassNode> jei) throws Exception {
        String own = ownClass.replace('.', '/');
        ClassNode ownNode = readClass(ownClass, 0);
        if (ownNode == null) {
            return ownClass;
        }
        List<ClassNode> ownClasses = new ArrayList<>();
        ownClasses.add(ownNode);
        for (InnerClassNode inner : ownNode.innerClasses) {
            if (inner.name.startsWith(own + "$")) {
                ClassNode node = readClass(inner.name.replace('/', '.'), 0);
                if (node == null) {
                    return inner.name;
                }
                ownClasses.add(node);
            }
        }
        for (ClassNode node : ownClasses) {
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn : method.instructions) {
                    String missing = missingReference(insn, jei);
                    if (missing != null) {
                        return missing;
                    }
                }
            }
        }
        return null;
    }

    private static boolean annotated(List<AnnotationNode> annotations) {
        if (annotations != null) {
            for (AnnotationNode annotation : annotations) {
                if (SHADOW.equals(annotation.desc)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** JEI's PluginCaller logs a failed plugin with its class as the first value, which PluginCallerMixin reads. */
    private static boolean logsPluginErrors(ClassNode pluginCaller) {
        if (pluginCaller == null) {
            return false;
        }
        for (MethodNode method : pluginCaller.methods) {
            if (!method.name.equals("callOnPlugins")) {
                continue;
            }
            boolean message = false;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof LdcInsnNode ldc && "Caught an error from mod plugin: {} {}".equals(ldc.cst)) {
                    message = true;
                } else if (message && insn instanceof MethodInsnNode call && call.owner.equals("org/apache/logging/log4j/Logger")
                    && call.name.equals("error") && call.desc.equals(LOG_ERROR)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** What a JEI reference in NEI's starter points to, if the installed JEI lacks it. */
    private static String missingReference(AbstractInsnNode insn, Map<String, ClassNode> jei) throws Exception {
        if (insn instanceof MethodInsnNode call) {
            return missingMember(call.owner, call.name, call.desc, true, jei);
        }
        if (insn instanceof FieldInsnNode field) {
            return missingMember(field.owner, field.name, field.desc, false, jei);
        }
        if (insn instanceof TypeInsnNode type) {
            return missingClass(Type.getObjectType(type.desc), jei);
        }
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type type) {
            return missingClass(type, jei);
        }
        if (insn instanceof InvokeDynamicInsnNode indy) {
            for (Object arg : indy.bsmArgs) {
                if (arg instanceof Handle handle) {
                    boolean method = handle.getTag() > Opcodes.H_PUTSTATIC;
                    String missing = missingMember(handle.getOwner(), handle.getName(), handle.getDesc(), method, jei);
                    if (missing != null) {
                        return missing;
                    }
                }
            }
        }
        return null;
    }

    private static String missingClass(Type type, Map<String, ClassNode> jei) throws Exception {
        if (type.getSort() == Type.ARRAY) {
            type = type.getElementType();
        }
        if (type.getSort() != Type.OBJECT || !type.getInternalName().startsWith("mezz/jei/")) {
            return null;
        }
        return jeiClass(type.getClassName(), jei) == null ? type.getClassName() : null;
    }

    private static String missingMember(String owner, String name, String desc, boolean method, Map<String, ClassNode> jei) throws Exception {
        if (!owner.startsWith("mezz/jei/")) {
            return null;
        }
        String className = owner.replace('/', '.');
        ClassNode node = jeiClass(className, jei);
        if (node == null) {
            return className;
        }
        return findsMember(node, name, desc, method, jei) ? null : className + "." + name + desc;
    }

    /**
     * Whether the class or one of its supertypes declares the member. A supertype from outside JEI (Record, a Minecraft
     * class) can't be checked here and counts as having it; java.lang.Object only has its own few methods.
     */
    private static boolean findsMember(ClassNode node, String name, String desc, boolean method, Map<String, ClassNode> jei) throws Exception {
        if (declares(node, name, desc, method)) {
            return true;
        }
        List<String> supers = new ArrayList<>(node.interfaces);
        if (node.superName != null) {
            supers.add(node.superName);
        }
        for (String type : supers) {
            if (type.startsWith("mezz/jei/")) {
                ClassNode parent = jeiClass(type.replace('/', '.'), jei);
                if (parent != null && findsMember(parent, name, desc, method, jei)) {
                    return true;
                }
            } else if (!type.equals("java/lang/Object")) {
                return true;
            } else if (method && List.of("toString", "hashCode", "equals", "getClass").contains(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean declares(ClassNode node, String name, String desc, boolean method) {
        if (method) {
            for (MethodNode m : node.methods) {
                if (m.name.equals(name) && m.desc.equals(desc)) {
                    return true;
                }
            }
        } else {
            for (FieldNode f : node.fields) {
                if (f.name.equals(name) && f.desc.equals(desc)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ClassNode jeiClass(String name, Map<String, ClassNode> jei) throws Exception {
        if (!jei.containsKey(name)) {
            jei.put(name, readClass(name, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES));
        }
        return jei.get(name);
    }

    /** The class file read into a ClassNode, or null if no class loader has it. */
    private static ClassNode readClass(String name, int flags) throws Exception {
        byte[] bytes = classBytes(name);
        if (bytes == null) {
            return null;
        }
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, flags);
        return node;
    }

    /** The class file, or null if no class loader has it. */
    private static byte[] classBytes(String name) throws Exception {
        String file = name.replace('.', '/') + ".class";
        for (ClassLoader loader : new ClassLoader[]{JeiFixPlugin.class.getClassLoader(), Thread.currentThread().getContextClassLoader()}) {
            if (loader == null) {
                continue;
            }
            try (InputStream in = loader.getResourceAsStream(file)) {
                if (in != null) {
                    return in.readAllBytes();
                }
            }
        }
        return null;
    }

    /**
     * The class as Mixin sees it, or null. On Forge and NeoForge (ModLauncher) Mixin only hands out a class with the
     * game's transformers run on it, so that is how it is asked.
     */
    private static ClassNode classNode(String name) throws Exception {
        try {
            return MixinService.getService().getBytecodeProvider().getClassNode(name, true);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (mixinClassName.endsWith(".PluginCallerMixin")) {
            System.setProperty(PLUGIN_CALLER_HOOKED, "true");
        }
    }
}
