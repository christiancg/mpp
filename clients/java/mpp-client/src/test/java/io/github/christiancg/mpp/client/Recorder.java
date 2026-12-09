package io.github.christiancg.mpp.client;

import io.github.christiancg.mpp.client.admin.Admin;
import io.github.christiancg.mpp.client.internal.ClientContext;
import io.github.christiancg.mpp.client.internal.RequestEncoder;
import io.github.christiancg.mpp.client.internal.ScriptRequestEncoder;
import io.github.christiancg.mpp.client.shared.SharedModules;
import io.github.christiancg.mpp.client.testing.RecordingChannel;
import io.github.christiancg.mpp.client.testing.TestContexts;

final class Recorder {
    final RecordingChannel channel = new RecordingChannel();
    final ClientContext context = TestContexts.recording(channel);
    final Project shop = new Project(context, "shop");
    final Collection<Document> orders = shop.collection("orders");
    final Admin admin = new Admin(context);
    final SharedModules sharedModules = new SharedModules(context);
    final RequestEncoder encoder = context.encoder();
    final ScriptRequestEncoder scripts = context.scripts();
}
