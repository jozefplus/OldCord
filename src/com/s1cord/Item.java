package com.s1cord;

public class Item {
    public String id, title, icon, extra;
    public boolean header;

    public Item(String id, String title, String icon) {
        this.id = id;
        this.title = title;
        this.icon = icon;
    }

    public static Item header(String title) {
        Item i = new Item(null, title, null);
        i.header = true;
        return i;
    }
}
