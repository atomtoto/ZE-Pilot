extension KeyedDecodingContainer {
    func hexBytes(forKey key: Key) throws -> [UInt8] {
        let text = try decode(String.self, forKey: key)
        guard let bytes = Hex.bytes(text), !bytes.isEmpty else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "\"\(text)\" is not hex bytes")
        }
        return bytes
    }

    func hexBytesIfPresent(forKey key: Key) throws -> [UInt8]? {
        contains(key) ? try hexBytes(forKey: key) : nil
    }

    func hexNumber<Value: FixedWidthInteger>(_ type: Value.Type = Value.self, forKey key: Key) throws -> Value {
        let text = try decode(String.self, forKey: key)
        guard let number = Hex.number(text), let value = Value(exactly: number) else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "\"\(text)\" is not a hex number")
        }
        return value
    }
}
