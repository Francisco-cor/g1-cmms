package com.g1.cmms.assets;

import java.util.List;

public record AssetTreeNode(AssetDto asset, List<AssetTreeNode> children) {}
