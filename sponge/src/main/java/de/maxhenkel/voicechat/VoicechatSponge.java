package de.maxhenkel.voicechat;

import com.google.inject.Inject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import de.maxhenkel.configbuilder.ConfigBuilder;
import de.maxhenkel.voicechat.command.VoicechatCommands;
import de.maxhenkel.voicechat.config.SpongeTranslations;
import de.maxhenkel.voicechat.config.Translations;
import de.maxhenkel.voicechat.intercompatibility.CommonCompatibilityManager;
import de.maxhenkel.voicechat.intercompatibility.SpongeCommonCompatibilityManager;
import de.maxhenkel.voicechat.net.SpongeNetManager;
import de.maxhenkel.voicechat.plugins.PluginManager;
import de.maxhenkel.voicechat.plugins.impl.SpongeVoicechatServiceImpl;
import io.leangen.geantyref.TypeToken;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.Server;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.config.ConfigDir;
import org.spongepowered.api.event.EventListenerRegistration;
import org.spongepowered.api.event.Listener;
import org.spongepowered.api.event.Order;
import org.spongepowered.api.event.lifecycle.RegisterChannelEvent;
import org.spongepowered.api.event.lifecycle.RegisterCommandEvent;
import org.spongepowered.api.event.lifecycle.StartedEngineEvent;
import org.spongepowered.api.network.ServerConnectionState;
import org.spongepowered.api.network.channel.raw.RawDataChannel;
import org.spongepowered.plugin.PluginContainer;
import org.spongepowered.plugin.builtin.jvm.Plugin;

import java.lang.invoke.MethodHandles;
import java.nio.file.Path;

@Plugin("voicechat")
public class VoicechatSponge extends Voicechat {

    public static VoicechatSponge INSTANCE;
    private final PluginContainer container;
    public final SpongeVoicechatServiceImpl apiService;
    private final Path dataFolder;
    private Voicechat voicechat;

    @Inject
    public VoicechatSponge(PluginContainer container, @ConfigDir(sharedRoot = false) Path dataFolder) {
        this.container = container;
        this.apiService = new SpongeVoicechatServiceImpl();
        this.dataFolder = dataFolder;

        INSTANCE = this;

        // We initialise very early so things are ready for the RegisterChannelEvent
        voicechat = new Voicechat() {
            @Override
            public Path getVoicechatConfigFolderInternal() {
                return dataFolder;
            }

            @Override
            protected void initPlugins() {
                //NOOP, this is initialized later so the apiService can gather all plugin registrations
            }

            @Override
            protected void registerCommands() {
                //NOOP, since commands need to get registered even earlier
            }

            @Override
            protected Translations createTranslations(ConfigBuilder builder) {
                return new SpongeTranslations(builder);
            }

            @Override
            public Loader getLoader() {
                return Loader.SPONGE;
            }
        };
        voicechat.initialize();

        Sponge.eventManager().registerListeners(container, CommonCompatibilityManager.INSTANCE, MethodHandles.lookup());
        // Sponge can't parse the nested generics of this event in methods annotated with @Listener
        Sponge.eventManager().registerListener(EventListenerRegistration.builder(new TypeToken<RegisterCommandEvent<LiteralArgumentBuilder<CommandSourceStack>>>() {
        }).plugin(container).order(Order.DEFAULT).listener(this::onRegisterCommands).build());
    }

    @Listener
    public void onRegisterChannels(RegisterChannelEvent event) {
        final SpongeCommonCompatibilityManager instance = (SpongeCommonCompatibilityManager) CommonCompatibilityManager.INSTANCE;
        final SpongeNetManager netManager = (SpongeNetManager) instance.getNetManager();
        netManager.getOutgoingChannels().forEach((location, receiver) -> {
            final RawDataChannel channel = event.register(ResourceKey.of(location.getNamespace(), location.getPath()), RawDataChannel.class);
            channel.play().addHandler(ServerConnectionState.Game.class, receiver);
        });

        netManager.getIncomingChannels().forEach(location -> {
            event.register(ResourceKey.of(location.getNamespace(), location.getPath()), RawDataChannel.class);
        });
    }

    // Sponge only takes complete command builders, so the commands are collected in a dispatcher of our own first.
    // This is called again when the data packs are reloaded, which discards all commands.
    private void onRegisterCommands(RegisterCommandEvent<LiteralArgumentBuilder<CommandSourceStack>> event) {
        final CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        final SpongeCommonCompatibilityManager manager = (SpongeCommonCompatibilityManager) CommonCompatibilityManager.INSTANCE;
        manager.onRegisterCommands(dispatcher);
        VoicechatCommands.register(dispatcher);

        for (CommandNode<CommandSourceStack> node : dispatcher.getRoot().getChildren()) {
            if (!(node instanceof LiteralCommandNode<CommandSourceStack> literal)) {
                continue;
            }
            // createBuilder doesn't copy the children
            final LiteralArgumentBuilder<CommandSourceStack> builder = literal.createBuilder();
            literal.getChildren().forEach(builder::then);
            event.register(container, builder, literal.getLiteral());
        }
    }

    @Listener
    public void onServerStart(StartedEngineEvent<Server> event) {
        PluginManager.instance().init();
    }

    public PluginContainer getContainer() {
        return container;
    }

    @Override
    public Loader getLoader() {
        return Loader.SPONGE;
    }
}
