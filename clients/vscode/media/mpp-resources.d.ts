declare namespace resources {
    function get(name: string): any;
    function has(name: string): boolean;
    function names(): string[];
    function instantiate(name: string): any;
}
export = resources;
