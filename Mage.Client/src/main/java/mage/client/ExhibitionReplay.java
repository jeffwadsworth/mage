package mage.client;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import mage.client.ExhibitionDuel.Frame;
import mage.abilities.icon.CardIcon;
import mage.abilities.icon.CardIconImpl;
import mage.constants.SubType;
import mage.util.SubTypes;
import mage.view.CardView;
import mage.view.PermanentView;
import mage.view.MutateView;
import java.lang.reflect.Type;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Local, versioned recording of detached snapshots only. Never instantiate file-specified classes. */
final class ExhibitionReplay {
    private static final String FORMAT = "XMage exhibition 1";
    private static final int MAX_BYTES = 256 * 1024 * 1024;
    private static final int MAX_FRAME = 16 * 1024 * 1024;
    final List<Frame> frames;
    final int selected;

    ExhibitionReplay(List<Frame> frames, int selected) {
        this.frames = new ArrayList<>(frames);
        this.selected = selected;
    }

    void save(Path target) throws IOException {
        Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), ".exhibition-", ".tmp");
        try {
            Gson codec = codec();
            try (OutputStream file = Files.newOutputStream(temp);
                 DataOutputStream out = new DataOutputStream(new GZIPOutputStream(file))) {
                out.writeUTF(FORMAT);
                out.writeInt(selected);
                out.writeInt(frames.size());
                int remaining = MAX_BYTES;
                for (Frame frame : frames) {
                    byte[] bytes = codec.toJson(frame).getBytes(StandardCharsets.UTF_8);
                    if (bytes.length > MAX_FRAME || (remaining -= bytes.length) < 0) {
                        throw new IOException("Recording exceeds the replay size limit.");
                    }
                    out.writeInt(bytes.length);
                    out.write(bytes);
                }
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static ExhibitionReplay load(Path path) throws IOException {
        Gson codec = codec();
        try (InputStream file = Files.newInputStream(path);
             DataInputStream in = new DataInputStream(new GZIPInputStream(file))) {
            if (!FORMAT.equals(in.readUTF())) {
                throw new IOException("Unsupported exhibition replay version.");
            }
            int selected = in.readInt();
            int count = in.readInt();
            require(selected >= 0 && selected < count);
            List<Frame> frames = new ArrayList<>();
            int remaining = MAX_BYTES;
            for (int i = 0; i < count; i++) {
                int size = in.readInt();
                require(size > 0 && size <= MAX_FRAME && size <= remaining);
                remaining -= size;
                byte[] bytes = new byte[size];
                in.readFully(bytes);
                Frame frame = codec.fromJson(new String(bytes, StandardCharsets.UTF_8), Frame.class);
                require(frame.title != null && frame.boards.length == 2 && frame.moves != null
                        && frame.events != null && frame.stack != null && frame.previews.size() <= 5);
                for (ExhibitionPosition.Preview preview : frame.previews) {
                    require(preview.sources != null);
                    checkLinks(preview.links);
                }
                if (frame.before != null) {
                    checkPosition(frame.before);
                }
                checkPosition(frame.after);
                frames.add(frame);
            }
            require(in.read() == -1); // consume and verify gzip checksum before replacing history
            return new ExhibitionReplay(frames, selected);
        } catch (RuntimeException | EOFException e) {
            throw new IOException("Incomplete or invalid exhibition replay.", e);
        }
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) {
            throw new IOException("Invalid exhibition replay.");
        }
    }

    private static void checkLinks(List<ExhibitionPosition.Link> links) throws IOException {
        for (ExhibitionPosition.Link link : links) {
            require(link.from != null && link.to != null && link.kind != null);
        }
    }

    private static void checkPosition(ExhibitionPosition position) throws IOException {
        require(position.sides.length == 2 && !position.stack.contains(null));
        // Older recordings kept an attack arrow after its endpoint disappeared.
        position.links.removeIf(link -> link.kind == ExhibitionPosition.Kind.ATTACK
                && link.from != null && link.to == null);
        checkLinks(position.links);
        for (ExhibitionPosition.Side side : position.sides) {
            require(side.id != null && side.name != null && side.faceDown != null);
            for (List<CardView> zone : Arrays.asList(side.library, side.exile, side.graveyard,
                    side.creatures, side.resources, side.hand)) {
                require(!zone.contains(null));
            }
        }
    }

    private static Gson codec() {
        return new GsonBuilder().registerTypeHierarchyAdapter(CardView.class, new Cards()).create();
    }

    // Library faces are shared by hundreds of decisions. Reference only identical snapshots,
    // never a UUID alone (the same permanent can change between two consecutive frames).
    private static final class Cards extends TypeAdapter<CardView> {
        private final Map<CardView, Integer> written = new IdentityHashMap<>();
        private final List<CardView> read = new ArrayList<>();
        private final Gson faces = new GsonBuilder()
                .registerTypeAdapter(CardIcon.class, (JsonDeserializer<CardIcon>)
                        (json, type, context) -> context.deserialize(json, CardIconImpl.class))
                .registerTypeAdapter(SubTypes.class, new Types())
                .registerTypeAdapter(MutateView.class, new MergedCards()).create();

        @Override
        public void write(JsonWriter out, CardView card) throws IOException {
            if (card == null) {
                out.nullValue();
            } else if (written.containsKey(card)) {
                out.value(written.get(card));
            } else {
                written.put(card, written.size());
                out.beginArray().value(card instanceof PermanentView);
                faces.toJson(card, card.getClass(), out);
                out.endArray();
            }
        }

        @Override
        public CardView read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            if (in.peek() == JsonToken.NUMBER) {
                return read.get(in.nextInt());
            }
            in.beginArray();
            Class<? extends CardView> type = in.nextBoolean() ? PermanentView.class : CardView.class;
            CardView card = faces.fromJson(in, type);
            require(card.getId() != null && card.getName() != null);
            in.endArray();
            read.add(card);
            return card;
        }
    }

    // MutateView is a map with its own permanent identity and no default constructor.
    private static final class MergedCards implements JsonSerializer<MutateView>, JsonDeserializer<MutateView> {
        @Override
        public JsonElement serialize(MutateView view, Type type, JsonSerializationContext context) {
            JsonObject value = new JsonObject();
            value.addProperty("name", view.getName());
            value.add("id", context.serialize(view.getId()));
            value.add("cards", context.serialize(view.values().toArray(new CardView[0])));
            return value;
        }

        @Override
        public MutateView deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            JsonObject value = json.getAsJsonObject();
            MutateView view = new MutateView(value.get("name").getAsString(),
                    context.deserialize(value.get("id"), UUID.class));
            CardView[] cards = context.deserialize(value.get("cards"), CardView[].class);
            for (CardView card : cards) {
                view.put(card.getId(), card);
            }
            return view;
        }
    }

    // Gson's default list adapter would discard the two all-types flags.
    private static final class Types extends TypeAdapter<SubTypes> {
        @Override
        public void write(JsonWriter out, SubTypes types) throws IOException {
            if (types == null) {
                out.nullValue();
                return;
            }
            out.beginArray().value(types.isAllCreatureTypes()).value(types.isAllNonbasicLandTypes());
            for (SubType type : types) {
                out.value(type.name());
            }
            out.endArray();
        }

        @Override
        public SubTypes read(JsonReader in) throws IOException {
            in.beginArray();
            SubTypes types = new SubTypes();
            types.setIsAllCreatureTypes(in.nextBoolean());
            types.setIsAllNonbasicLandTypes(in.nextBoolean());
            while (in.hasNext()) {
                types.add(SubType.valueOf(in.nextString()));
            }
            in.endArray();
            return types;
        }
    }
}
