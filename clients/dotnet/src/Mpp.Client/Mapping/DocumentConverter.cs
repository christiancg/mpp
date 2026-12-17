using System;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.Json.Serialization;

namespace Mpp.Client.Mapping;

internal sealed class DocumentConverter : JsonConverter<Document>
{
    public override Document Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options) =>
        JsonNode.Parse(ref reader) is JsonObject node
            ? Document.Wrap(node)
            : throw new JsonException("expected an object for a Document");

    public override void Write(Utf8JsonWriter writer, Document value, JsonSerializerOptions options) => value.Node.WriteTo(writer);
}
